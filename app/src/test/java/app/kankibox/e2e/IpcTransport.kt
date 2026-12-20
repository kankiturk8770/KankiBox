package app.kankibox.e2e

import app.kankibox.core.FrameReceiver
import app.kankibox.core.FrameTransport
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The desktop Concord binary as a [FrameTransport], so the app's own RPC client, importer and
 * profile builder can be run against the real core on a development machine. It speaks the core's
 * host side (crates/ipc): listen on loopback, hand the core a session token on stdin, answer its
 * HMAC handshake, then exchange u32-LE length-prefixed JSON frames.
 *
 * The core runs from the filesystem root, not from [workDir] (where its log goes): in the app it
 * runs inside the app's process, whose working directory is `/`, so a relative path the app hands
 * it must fail here as it does on a phone.
 */
class IpcTransport(private val binary: File, private val workDir: File) : FrameTransport, AutoCloseable {
    private var process: Process? = null
    private var socket: Socket? = null
    private var output: OutputStream? = null
    private var reader: Thread? = null

    override fun open(receiver: FrameReceiver): Long {
        val token = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        server.soTimeout = ACCEPT_TIMEOUT_MS
        val started = ProcessBuilder(binary.path, server.localPort.toString())
            .directory(File("/"))
            .redirectErrorStream(true)
            .redirectOutput(File(workDir, "core.log"))
            .start()
        process = started
        started.outputStream.use { it.write("$token\n".toByteArray()) }
        val connection = server.use { it.accept() }
        connection.soTimeout = 0
        respond(connection.getInputStream(), connection.getOutputStream(), token.toByteArray())
        socket = connection
        output = connection.getOutputStream()
        reader = Thread({ pump(DataInputStream(connection.getInputStream()), receiver) }, "core-ipc").apply {
            isDaemon = true
            start()
        }
        return 1
    }

    override fun send(session: Long, frame: ByteArray): Boolean {
        val out = output ?: return false
        synchronized(out) {
            out.write(le32(frame.size))
            out.write(frame)
            out.flush()
        }
        return true
    }

    override fun close(session: Long) = close()

    override fun close() {
        socket?.close()
        process?.let { core ->
            core.destroy()
            if (!core.waitFor(STOP_TIMEOUT_S, TimeUnit.SECONDS)) core.destroyForcibly()
        }
        reader?.join(TimeUnit.SECONDS.toMillis(STOP_TIMEOUT_S))
    }

    private fun pump(input: DataInputStream, receiver: FrameReceiver) {
        try {
            while (true) {
                val header = ByteArray(4)
                input.readFully(header)
                val length = (header[0].toInt() and 0xff) or ((header[1].toInt() and 0xff) shl 8) or
                    ((header[2].toInt() and 0xff) shl 16) or ((header[3].toInt() and 0xff) shl 24)
                require(length in 0..MAX_FRAME) { "frame of $length bytes" }
                val body = ByteArray(length)
                input.readFully(body)
                if (!receiver.onFrame(body)) break
            }
        } catch (closed: java.io.IOException) {
            // The socket closed: the session ends below.
        } finally {
            receiver.onClosed()
        }
    }

    /** The listener's side of `crates/ipc/src/auth.rs`: nonce + proof out, the initiator's proof in. */
    private fun respond(input: InputStream, output: OutputStream, token: ByteArray) {
        val data = DataInputStream(input)
        val theirs = receive(data, NONCE)
        val ours = ByteArray(NONCE).also(SecureRandom()::nextBytes)
        val frame = ours + proof(token, RESPONDER, theirs, ours)
        output.write(le32(frame.size) + frame)
        output.flush()
        val claimed = receive(data, PROOF)
        check(MessageDigest.isEqual(claimed, proof(token, INITIATOR, theirs, ours))) { "the core's handshake proof did not match" }
    }

    private fun receive(input: DataInputStream, length: Int): ByteArray {
        val header = ByteArray(4)
        input.readFully(header)
        check(header.contentEquals(le32(length))) { "unexpected handshake frame" }
        return ByteArray(length).also(input::readFully)
    }

    private fun proof(token: ByteArray, role: Byte, initiator: ByteArray, responder: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(token, "HmacSHA256")) }
        mac.update("concord-ipc/1".toByteArray())
        mac.update(role)
        mac.update(initiator)
        mac.update(responder)
        return mac.doFinal()
    }

    private fun le32(value: Int) = byteArrayOf(value.toByte(), (value shr 8).toByte(), (value shr 16).toByte(), (value shr 24).toByte())

    private companion object {
        const val NONCE = 16
        const val PROOF = 32
        const val INITIATOR: Byte = 1
        const val RESPONDER: Byte = 2
        const val ACCEPT_TIMEOUT_MS = 10_000
        const val STOP_TIMEOUT_S = 5L
        const val MAX_FRAME = 64 * 1024 * 1024
    }
}

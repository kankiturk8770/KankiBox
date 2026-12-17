package app.kankibox.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** How frames reach the core; [NativeTransport] in the app, a fake core in tests. */
interface FrameTransport {
    fun open(receiver: FrameReceiver): Long

    fun send(session: Long, frame: ByteArray): Boolean

    fun close(session: Long)
}

object NativeTransport : FrameTransport {
    override fun open(receiver: FrameReceiver): Long = NativeCore.openSession(receiver)

    override fun send(session: Long, frame: ByteArray): Boolean = NativeCore.sendFrame(session, frame)

    override fun close(session: Long) = NativeCore.closeSession(session)
}

/**
 * The calls a session must answer before any other: Concord refuses every request on a connection
 * whose first call was not `core.hello`. Run with the new session's own [call].
 */
fun interface Handshake {
    suspend fun run(call: suspend (method: String, params: JsonObject?) -> JsonElement)
}

/**
 * A JSON-RPC 2.0 client of Concord's control API (schema/api.json): unary calls with a deadline,
 * and streams with credit (`$/credit`) and cancellation (`$/cancel`). One session at a time; a
 * session the core closes is opened again by the next call, and every session opened runs
 * [handshake] before anything else is sent on it.
 */
class RpcClient(private val transport: FrameTransport, private val handshake: Handshake = Handshake {}) {
    private val lock = Any()
    private val opening = Mutex()
    private var session: Session? = null
    private val nextId = AtomicLong(1)

    /** Calls [method] and returns its `result`; throws [CoreCallException] for an error answer. */
    suspend fun call(method: String, params: JsonObject? = null, timeoutMs: Long = DEFAULT_TIMEOUT_MS): JsonElement =
        callOn(session(), method, params, timeoutMs)

    /** Opens a session and runs the handshake now, so a core that cannot start fails here. */
    suspend fun connect() {
        session()
    }

    private suspend fun callOn(current: Session, method: String, params: JsonObject?, timeoutMs: Long): JsonElement {
        val id = nextId.getAndIncrement()
        val reply = CompletableDeferred<JsonElement>()
        current.pending[id] = Pending(method, reply, null)
        try {
            current.send(request(id, method, params))
            return withTimeout(timeoutMs) { reply.await() }
        } catch (timeout: TimeoutCancellationException) {
            current.cancel(id)
            throw CoreCallException(method, TIMEOUT_CODE, "timeout", "no answer within $timeoutMs ms")
        } finally {
            current.pending.remove(id)
        }
    }

    /**
     * Subscribes to the stream [method]: emits its snapshot (when it has one) and then every event,
     * until the collector stops, which cancels the subscription.
     */
    fun stream(method: String, params: JsonObject? = null): Flow<JsonElement> = flow {
        val current = session()
        val id = nextId.getAndIncrement()
        val state = StreamState(Channel(STREAM_BUFFER))
        val reply = CompletableDeferred<JsonElement>()
        current.pending[id] = Pending(method, reply, state)
        val withCredit = buildJsonObject {
            params?.forEach { (key, value) -> put(key, value) }
            put("credit", CREDIT)
        }
        try {
            current.send(request(id, method, withCredit))
            val answer = try {
                withTimeout(DEFAULT_TIMEOUT_MS) { reply.await() }.jsonObject
            } catch (timeout: TimeoutCancellationException) {
                throw CoreCallException(method, TIMEOUT_CODE, "timeout", "no answer within $DEFAULT_TIMEOUT_MS ms")
            }
            answer["snapshot"]?.takeUnless { it is JsonNull }?.let { emit(it) }
            for (batch in state.events) {
                when (batch) {
                    is Batch.Events -> {
                        batch.items.forEach { emit(it) }
                        current.credit(batch.sub)
                    }
                    is Batch.Resync -> throw StreamResyncException(method)
                }
            }
        } finally {
            current.pending.remove(id)
            state.sub?.let { current.streams.remove(it) }
            current.cancel(id)
        }
    }

    /** Ends the session; pending calls fail with [CoreUnavailableException]. */
    fun close() {
        val closing = synchronized(lock) { session.also { session = null } } ?: return
        closing.close()
    }

    private fun live(): Session? = synchronized(lock) { session?.takeIf { it.open } }

    /** The open session, or a new one that has completed [handshake]; one opening at a time. */
    private suspend fun session(): Session = live() ?: opening.withLock {
        live() ?: Session(transport).also { fresh ->
            try {
                handshake.run { method, params -> callOn(fresh, method, params, DEFAULT_TIMEOUT_MS) }
            } catch (error: Throwable) {
                fresh.close()
                throw error
            }
            synchronized(lock) { session = fresh }
        }
    }

    private fun request(id: Long, method: String, params: JsonObject?): ByteArray =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            if (params != null) put("params", params)
        }.toString().encodeToByteArray()

    private sealed interface Batch {
        data class Events(val sub: Long, val items: List<JsonElement>) : Batch

        data object Resync : Batch
    }

    private class StreamState(val events: Channel<Batch>) {
        @Volatile var sub: Long? = null
    }

    private class Pending(val method: String, val reply: CompletableDeferred<JsonElement>, val stream: StreamState?)

    private class Session(private val transport: FrameTransport) : FrameReceiver {
        val pending = ConcurrentHashMap<Long, Pending>()
        val streams = ConcurrentHashMap<Long, StreamState>()

        @Volatile var open = true
            private set

        private val id: Long = try {
            transport.open(this)
        } catch (error: RuntimeException) {
            throw CoreUnavailableException("the core could not open a session", error)
        }

        fun send(frame: ByteArray) {
            if (!open || !transport.send(id, frame)) {
                throw CoreUnavailableException("the core session is closed")
            }
        }

        fun credit(sub: Long) {
            notify("\$/credit", buildJsonObject { put("sub", sub); put("n", 1) })
        }

        fun cancel(requestId: Long) {
            notify("\$/cancel", buildJsonObject { put("id", requestId) })
        }

        private fun notify(method: String, params: JsonObject) {
            if (!open) return
            val frame = buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", method)
                put("params", params)
            }.toString().encodeToByteArray()
            transport.send(id, frame)
        }

        fun close() {
            if (!open) return
            transport.close(id)
            onClosed()
        }

        override fun onFrame(frame: ByteArray): Boolean {
            val message = try {
                CoreJson.parseToJsonElement(frame.decodeToString()).jsonObject
            } catch (error: IllegalArgumentException) {
                // A frame that is not JSON is a core bug: report it, keep the session for the rest.
                android.util.Log.e("KankiBox", "rpc: dropped a frame that is not JSON (${frame.size} bytes)", error)
                return true
            }
            val method = message["method"]?.jsonPrimitive?.contentOrNull
            if (method == "\$/event") {
                message["params"]?.jsonObject?.let(::onEvent)
                return true
            }
            val requestId = message["id"]?.jsonPrimitive?.longOrNull ?: return true
            val waiting = pending[requestId] ?: return true
            val error = message["error"]?.jsonObject
            if (error != null) {
                waiting.reply.completeExceptionally(errorOf(waiting.method, error))
                return true
            }
            val result = message["result"] ?: JsonNull
            waiting.stream?.let { stream ->
                result.jsonObject["sub"]?.jsonPrimitive?.longOrNull?.let { sub ->
                    stream.sub = sub
                    streams[sub] = stream
                }
            }
            waiting.reply.complete(result)
            return true
        }

        private fun onEvent(params: JsonObject) {
            val sub = params["sub"]?.jsonPrimitive?.longOrNull ?: return
            val stream = streams[sub] ?: return
            val batch = when {
                params["resync"]?.jsonPrimitive?.contentOrNull == "true" -> Batch.Resync
                else -> Batch.Events(sub, params["data"]?.jsonArray.orEmpty())
            }
            // The core sends at most CREDIT batches before the next credit, so the buffer never fills.
            stream.events.trySend(batch)
        }

        override fun onClosed() {
            if (!open) return
            open = false
            val closed = CoreUnavailableException("the core closed the session")
            pending.values.forEach { it.reply.completeExceptionally(closed) }
            streams.values.forEach { it.events.close(closed) }
            streams.clear()
        }

        private fun errorOf(method: String, error: JsonObject): CoreCallException {
            val code = error["code"]?.jsonPrimitive?.intOrNull ?: 0
            val text = error["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val kind = error["data"]?.let { data ->
                (data as? JsonObject)?.get("kind")?.jsonPrimitive?.contentOrNull
            }
            return CoreCallException(method, code, kind, text.ifEmpty { "error $code" })
        }
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000L
        const val CREDIT = 4
        const val STREAM_BUFFER = CREDIT + 2
        const val TIMEOUT_CODE = -32015
    }
}

private fun Iterable<JsonElement>?.orEmpty(): List<JsonElement> = this?.toList() ?: emptyList()

/** Reads `value` as an Int where the schema says integer. */
internal fun JsonElement.asInt(): Int = jsonPrimitive.int

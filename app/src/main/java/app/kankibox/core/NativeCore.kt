package app.kankibox.core

/**
 * The natives of `libkankibox.so` (core/src/glue.rs) over Concord's `libconcord.so`. Loading the
 * class loads both libraries; the core starts once per process in `JNI_OnLoad`. Call nothing here
 * while [loadError] is set: the natives are then missing.
 */
object NativeCore {
    /**
     * Why the libraries did not load (an APK built for another ABI, a damaged install), or null.
     * Kept instead of thrown so the app reports it and stays open, rather than crashing on start.
     */
    val loadError: UnsatisfiedLinkError? = try {
        System.loadLibrary("concord")
        System.loadLibrary("kankibox")
        null
    } catch (error: UnsatisfiedLinkError) {
        error
    }

    /** Opens a JSON-RPC session whose frames reach [receiver]; throws when the core did not start. */
    @JvmStatic external fun openSession(receiver: FrameReceiver): Long

    /** Queues one frame on [session]; false when the session no longer exists. */
    @JvmStatic external fun sendFrame(session: Long, frame: ByteArray): Boolean

    @JvmStatic external fun closeSession(session: Long)

    /** Makes [host] the one the core asks for `protect` and connection owners; null clears it. */
    @JvmStatic external fun setPlatformHost(host: PlatformHost?): Boolean

    /** Hands [fd] to the core, which owns and closes it from now on; 0 means the core is not up. */
    @JvmStatic external fun adoptFd(fd: Int): Long
}

/** Receives a session's frames, one at a time, on a core thread. */
interface FrameReceiver {
    /** Returns false once the receiver is gone, which ends the session. */
    fun onFrame(frame: ByteArray): Boolean

    fun onClosed()
}

/** The VpnService side of the core, called from any core thread. */
interface PlatformHost {
    fun protect(fd: Int): Boolean

    /** The uid owning the connection between two `host:port` addresses, or -1. */
    fun resolveUid(protocol: Int, source: String, target: String): Int

    fun resolvePackage(uid: Int): String
}

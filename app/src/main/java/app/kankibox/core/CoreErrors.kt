package app.kankibox.core

/** A JSON-RPC error the core answered (schema/api.json `errors`). */
class CoreCallException(
    val method: String,
    val code: Int,
    val kind: String?,
    override val message: String,
) : Exception("$method: $message")

/** The session ended (the core closed it, or it could not be opened). */
class CoreUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The core asked a stream's subscriber to subscribe again (`resync`). */
class StreamResyncException(val method: String) : Exception("$method: resync requested")

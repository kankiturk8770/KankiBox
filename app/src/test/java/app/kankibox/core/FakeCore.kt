package app.kankibox.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A stand-in for Concord at the frame boundary: it records every frame the client sends and
 * answers through [answer], which returns the reply frames for one request (none to stay silent).
 * Replies are delivered synchronously, as the native session's core thread would.
 */
class FakeCore(private val answer: FakeCore.(method: String, id: Long?, params: JsonObject?) -> List<JsonObject>) : FrameTransport {
    val sent = CopyOnWriteArrayList<JsonObject>()
    var receiver: FrameReceiver? = null
        private set
    var opened = 0
        private set

    override fun open(receiver: FrameReceiver): Long {
        this.receiver = receiver
        opened++
        return opened.toLong()
    }

    override fun send(session: Long, frame: ByteArray): Boolean {
        val message = CoreJson.parseToJsonElement(frame.decodeToString()).jsonObject
        sent += message
        val method = message["method"]!!.jsonPrimitive.content
        val id = message["id"]?.jsonPrimitive?.long
        answer(method, id, message["params"] as? JsonObject).forEach(::deliver)
        return true
    }

    override fun close(session: Long) {
        receiver?.onClosed()
    }

    fun deliver(message: JsonObject) {
        receiver!!.onFrame(message.toString().encodeToByteArray())
    }

    fun methods(): List<String> = sent.map { it["method"]!!.jsonPrimitive.content }

    companion object {
        fun result(id: Long?, result: JsonElement) = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", result)
        }

        fun error(id: Long?, code: Int, message: String) = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("error", buildJsonObject { put("code", code); put("message", message); put("data", buildJsonObject { put("kind", "invalid") }) })
        }

        fun event(sub: Long, seq: String, data: List<JsonElement>) = buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", "\$/event")
            put("params", buildJsonObject {
                put("sub", sub)
                put("seq", kotlinx.serialization.json.JsonPrimitive(seq.toBigInteger()))
                put("data", kotlinx.serialization.json.JsonArray(data))
            })
        }

        /** Answers the handshake so [CoreApi.ensureReady] passes. */
        fun handshake(method: String, id: Long?): List<JsonObject>? = when (method) {
            "core.hello" -> listOf(result(id, buildJsonObject { put("protocol", 1) }))
            "core.init" -> listOf(result(id, JsonObject(emptyMap())))
            else -> null
        }
    }
}

package app.kankibox.importer

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * The defaults every imported proxy gets, whatever format it came in, so the same server behaves
 * the same from a link, a file or a subscription:
 * - REALITY sends the hybrid ML-KEM key share, as Xray's Chrome fingerprint does: without it the
 *   ClientHello does not look like Chrome and is blocked on filtered networks.
 * - REALITY always has a browser fingerprint (it cannot run without one).
 * - Protocols that relay UDP do so (games, calls, QUIC), as v2rayNG does.
 * - ALPN lists hold no empty entry: VMess links carry `"alpn": ""`, which reads as `[""]`, and the
 *   core's TLS refuses an empty protocol name at every connection.
 * - VMess bodies are always encrypted: current Xray clients, v2rayNG's among them, send `none` and
 *   `zero` as AES-128-GCM, and current Xray servers refuse an unencrypted VMess request.
 * - Every proxy has a readable, bounded name (a Clash profile's servers keep theirs).
 */
object Hardening {
    const val MAX_NAME = 64

    /**
     * [keepName] keeps the name exactly as written, for servers of a Clash profile: its groups and
     * rules name them, so a tidied name would no longer match.
     */
    fun apply(proxy: JsonObject, keepName: Boolean = false): JsonObject {
        val out = proxy.toMutableMap()
        val type = out.text("type")?.lowercase().orEmpty()
        (out["reality-opts"] as? JsonObject)?.let { reality ->
            out["reality-opts"] = JsonObject(reality + ("support-x25519mlkem768" to JsonPrimitive(true)))
            if (out.text("client-fingerprint").isNullOrEmpty()) out["client-fingerprint"] = JsonPrimitive("chrome")
        }
        if (type in UDP_RELAY && out["udp"] == null) out["udp"] = JsonPrimitive(true)
        if (type == "vmess" && out.text("cipher")?.lowercase() in PLAIN_VMESS) out["cipher"] = JsonPrimitive(VMESS_SEALED)
        (out["alpn"] as? JsonArray)?.let { alpn ->
            val named = alpn.filterNot { (it as? JsonPrimitive)?.contentOrNull.isNullOrBlank() }
            if (named.isEmpty()) out.remove("alpn") else out["alpn"] = JsonArray(named)
        }
        if (!keepName || out.text("name").isNullOrEmpty()) out["name"] = JsonPrimitive(nameOf(out, type))
        return JsonObject(out)
    }

    private fun nameOf(proxy: Map<String, JsonElement>, type: String): String {
        val given = proxy.text("name")?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
        val name = given.ifEmpty { "${type.ifEmpty { "proxy" }} ${proxy.text("server").orEmpty()}".trim() }
        return if (name.length > MAX_NAME) name.take(MAX_NAME - 1) + "…" else name
    }

    private fun Map<String, JsonElement>.text(key: String): String? = (this[key] as? JsonPrimitive)?.jsonPrimitive?.contentOrNull

    private val PLAIN_VMESS = setOf("none", "zero")
    private const val VMESS_SEALED = "aes-128-gcm"
    private val UDP_RELAY = setOf("ss", "ssr", "vmess", "vless", "trojan", "socks5", "snell", "anytls", "mieru")
}

package app.kankibox.importer

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * The one share-link option the core's VLESS and VMess readers drop: `allowInsecure=1` (or
 * `insecure=1`), which v2rayNG honours by not verifying the server certificate. Servers with a
 * self-signed certificate or an SNI their certificate does not name are shared this way; without
 * it their TLS handshake fails and nothing loads. The core reads it for Trojan itself.
 */
object LinkFlags {
    private val TYPES = setOf("vless", "vmess")
    private val KEYS = setOf("allowinsecure", "insecure")
    private val TRUE = setOf("1", "true")

    fun apply(line: String, proxy: JsonObject): JsonObject {
        val type = proxy.text("type")?.lowercase()
        if (type !in TYPES || proxy["tls"]?.jsonPrimitive?.booleanOrNull != true) return proxy
        if (proxy["skip-cert-verify"]?.jsonPrimitive?.booleanOrNull == true) return proxy
        val query = line.substringBefore('#').substringAfter('?', "")
        val insecure = query.split('&').any { pair ->
            pair.substringBefore('=').lowercase() in KEYS && pair.substringAfter('=', "").lowercase() in TRUE
        }
        return if (insecure) JsonObject(proxy + ("skip-cert-verify" to JsonPrimitive(true))) else proxy
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}

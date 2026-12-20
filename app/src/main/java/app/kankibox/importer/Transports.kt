package app.kankibox.importer

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The transports the core carries for VMess, VLESS and Trojan. It runs a network it does not know
 * as plain TCP, and Trojan over h2 or the HTTP header as plain TCP too, without a warning; no
 * server on such a transport answers that, so these proxies are left out of an import with the
 * reason instead of becoming servers that never connect. Everything else the core cannot run, its
 * own `validate.proxies` names.
 */
internal object Transports {
    private val V2RAY = setOf("", "tcp", "ws", "httpupgrade", "grpc", "h2", "http", "xhttp")
    private val TROJAN = setOf("", "tcp", "ws", "httpupgrade", "grpc", "xhttp")

    fun problem(proxy: JsonObject): String? {
        val type = proxy.text("type")?.lowercase()
        val supported = when (type) {
            "vmess", "vless" -> V2RAY
            "trojan" -> TROJAN
            else -> return null
        }
        val network = proxy.text("network")?.lowercase().orEmpty()
        return if (network in supported) null else "$type over '$network' is not supported by this core"
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}

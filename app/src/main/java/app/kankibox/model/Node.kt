package app.kankibox.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * One server: [proxy] is its definition as a Clash/Concord proxy map, exactly what the core runs.
 * [group] is the subscription it came from, or [MANUAL].
 */
@Serializable
data class Node(
    val id: String,
    val name: String,
    val proxy: JsonObject,
    val group: String = MANUAL,
    val addedAt: Long = 0,
    /** The share link it was imported from, given back as is when shared. */
    val link: String? = null,
) {
    val type: String get() = proxy.text("type").orEmpty().lowercase()

    /** The name a Clash profile's groups and rules know it by: as imported, whatever it was renamed to here. */
    val profileName: String get() = proxy.text("name") ?: name
    val server: String get() = proxy.text("server").orEmpty()
    val port: Int get() = proxy.text("port")?.toIntOrNull() ?: 0

    /** The transport under the protocol: tcp, ws, grpc, h2, xhttp, httpupgrade, quic, udp… */
    val transport: String
        get() = when (type) {
            "hysteria", "hysteria2", "tuic", "wireguard", "masque", "shadowquic" ->
                if (type == "masque") proxy.text("network") ?: "h3" else "udp"
            else -> when {
                proxy.obj("ws-opts")?.bool("v2ray-http-upgrade") == true -> "httpupgrade"
                else -> proxy.text("network") ?: "tcp"
            }
        }

    /** tls, reality or none. */
    val security: String
        get() = when {
            proxy["reality-opts"] != null -> "reality"
            proxy.bool("tls") == true -> "tls"
            type in TLS_ALWAYS -> "tls"
            else -> "none"
        }

    /** Whether the node carries UDP (games, calls, QUIC). */
    val supportsUdp: Boolean
        get() = when (type) {
            in UDP_NATIVE -> true
            else -> proxy.bool("udp") ?: false
        }

    companion object {
        const val MANUAL = "manual"
        private val TLS_ALWAYS = setOf("trojan", "hysteria", "hysteria2", "tuic", "anytls", "masque", "naive")
        private val UDP_NATIVE = setOf("hysteria", "hysteria2", "tuic", "wireguard", "masque", "shadowquic")
    }
}

// Saved and imported proxies are untrusted shapes: a key holding the wrong kind of value reads as absent.
internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

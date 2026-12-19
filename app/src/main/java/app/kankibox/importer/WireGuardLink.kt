package app.kankibox.importer

import kotlinx.serialization.json.JsonObject
import java.net.URLDecoder

/**
 * `wireguard://` links in the format v2rayNG writes and reads (fmt/WireguardFmt.kt), which panels
 * put in subscriptions next to VLESS and VMess:
 * `wireguard://<private key>@host:port?publickey=…&address=v4/32,v6/128&reserved=1,2,3&mtu=1280&presharedkey=…#name`.
 * The core has no reader for them; they become the same proxies as WireGuard `.conf` files.
 */
object WireGuardLink {
    private val SCHEMES = listOf("wireguard://", "wg://")

    /** v2rayNG's address when a link names none. */
    private const val DEFAULT_ADDRESS = "172.16.0.2/32"

    fun isLink(line: String): Boolean = SCHEMES.any { line.regionMatches(0, it, 0, it.length, ignoreCase = true) }

    fun parse(line: String): JsonObject {
        val body = line.trim().substringAfter("://")
        // Read by hand, not with java.net.URI: keys are base64, and a '/' left unescaped in the
        // private key would end the authority there.
        val withoutName = body.substringBefore('#')
        val authority = withoutName.substringBefore('?').trimEnd('/')
        val at = authority.lastIndexOf('@')
        if (at <= 0) throw ImportException("WireGuard link has no private key")
        val privateKey = decode(authority.substring(0, at))
        val endpoint = authority.substring(at + 1)
        if (endpoint.isEmpty()) throw ImportException("WireGuard link has no server")
        val query = queryOf(withoutName.substringAfter('?', ""))
        val publicKey = query["publickey"]?.takeIf { it.isNotEmpty() } ?: throw ImportException("WireGuard link has no server public key")
        val face = buildMap {
            put("privatekey", privateKey)
            put("address", query["address"]?.takeIf { it.isNotBlank() } ?: DEFAULT_ADDRESS)
            query["mtu"]?.takeIf { it.isNotBlank() }?.let { put("mtu", it) }
        }
        val peer = buildMap {
            put("publickey", publicKey)
            put("endpoint", endpoint)
            query["presharedkey"]?.takeIf { it.isNotBlank() }?.let { put("presharedkey", it) }
            query["reserved"]?.takeIf { it.isNotBlank() }?.let { put("reserved", it) }
            query["keepalive"]?.takeIf { it.isNotBlank() }?.let { put("persistentkeepalive", it) }
        }
        val name = nameOf(body.substringAfter('#', "")).trim().ifEmpty { "WireGuard ${endpoint.substringBeforeLast(':')}" }
        return WireGuardConf.proxy(face, peer, name)
    }

    private fun queryOf(raw: String): Map<String, String> =
        raw.split('&').filter { '=' in it }.associate { pair -> pair.substringBefore('=').lowercase() to decode(pair.substringAfter('=')) }

    /** Names are often written raw (`50% off`); one that is not valid percent-encoding is kept as written, as the core does. */
    private fun nameOf(raw: String): String = try {
        URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
    } catch (notEncoded: IllegalArgumentException) {
        raw
    }

    /** Percent-decoding that keeps a literal '+' of base64 keys. */
    private fun decode(value: String): String = try {
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    } catch (error: IllegalArgumentException) {
        throw ImportException("WireGuard link is malformed: ${error.message}")
    }
}

package app.kankibox.importer

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder

/**
 * `masque://` links in the format v2rayNG writes (fmt/MasqueFmt.kt):
 * `masque://<private key>@host:port/?publickey=…&address=v4,v6&dns=…&alpn=h3|h2&sni=…#name`.
 * The core has no reader for them, so they become Concord `masque` proxies here.
 */
object MasqueLink {
    const val SCHEME = "masque://"

    fun isLink(line: String): Boolean = line.regionMatches(0, SCHEME, 0, SCHEME.length, ignoreCase = true)

    fun parse(line: String): JsonObject {
        val uri = try {
            URI(line.trim())
        } catch (error: URISyntaxException) {
            throw ImportException("MASQUE link is malformed: ${error.reason}")
        }
        val host = uri.host?.trim('[', ']')?.takeIf { it.isNotEmpty() } ?: throw ImportException("MASQUE link has no server")
        val port = uri.port.takeIf { it in 1..65535 } ?: throw ImportException("MASQUE link has no valid port")
        val privateKey = uri.rawUserInfo?.let(::decode)?.takeIf { it.isNotEmpty() }
            ?: throw ImportException("MASQUE link has no private key")
        val query = queryOf(uri.rawQuery)
        val publicKey = query["publickey"]?.takeIf { it.isNotEmpty() }
            ?: throw ImportException("MASQUE link has no server public key")
        val alpn = query["alpn"]?.trim()?.lowercase()?.ifEmpty { null } ?: "h3"
        if (alpn != "h3" && alpn != "h2") throw ImportException("MASQUE link alpn must be h3 or h2, not $alpn")
        val addresses = query["address"].orEmpty().split(',').map { it.trim().substringBefore('/') }.filter { it.isNotEmpty() }
        val dns = query["dns"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val name = uri.rawFragment?.let(::decode)?.trim()?.ifEmpty { null } ?: "MASQUE $host"
        return buildJsonObject {
            put("name", name)
            put("type", "masque")
            put("server", host)
            put("port", port)
            put("network", alpn)
            put("private-key", privateKey)
            put("public-key", publicKey)
            addresses.firstOrNull { ':' !in it }?.let { put("ip", it) }
            addresses.firstOrNull { ':' in it }?.let { put("ipv6", it) }
            (query["sni"] ?: query["host"])?.takeIf { it.isNotEmpty() }?.let { put("sni", it) }
            if (dns.isNotEmpty()) {
                put("remote-dns-resolve", true)
                putJsonArray("dns") { dns.forEach { add(JsonPrimitive(it)) } }
            }
            put("udp", true)
        }
    }

    private fun queryOf(raw: String?): Map<String, String> =
        raw.orEmpty().split('&').filter { '=' in it }.associate { pair ->
            val key = pair.substringBefore('=').lowercase()
            key to decode(pair.substringAfter('='))
        }

    private fun decode(value: String): String = URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
}

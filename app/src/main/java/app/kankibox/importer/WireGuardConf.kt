package app.kankibox.importer

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * WireGuard and AmneziaWG `.conf` files ([Interface] + [Peer]) as Concord `wireguard` proxies. Every
 * AmneziaWG key is passed on as written (including H ranges such as `100-200` and I1–I5 packet
 * templates); the core validates them and reports what it cannot use.
 */
object WireGuardConf {
    fun isConf(text: String): Boolean = text.lineSequence().any { it.trim().equals("[Interface]", ignoreCase = true) }

    fun parse(text: String, fallbackName: String): JsonObject {
        val sections = sections(text)
        val face = sections.firstOrNull { it.first == "interface" }?.second
            ?: throw ImportException("WireGuard file has no [Interface] section")
        val peers = sections.filter { it.first == "peer" }.map { it.second }
        val peer = peers.firstOrNull() ?: throw ImportException("WireGuard file has no [Peer] section")
        if (peers.size > 1) throw ImportException("WireGuard files with more than one [Peer] are not supported")
        return proxy(face, peer, fallbackName)
    }

    /**
     * The proxy for one [Interface] ([face]) and its [Peer] ([peer]), keys lower-cased as in a
     * `.conf` file and list values comma-separated. [WireGuardLink] builds its proxies here too.
     */
    internal fun proxy(face: Map<String, String>, peer: Map<String, String>, name: String): JsonObject {
        val privateKey = face["privatekey"] ?: throw ImportException("WireGuard [Interface] has no PrivateKey")
        val publicKey = peer["publickey"] ?: throw ImportException("WireGuard [Peer] has no PublicKey")
        val endpoint = peer["endpoint"] ?: throw ImportException("WireGuard [Peer] has no Endpoint")
        val (host, port) = endpointOf(endpoint)
        val addresses = list(face["address"]).map { it.substringBefore('/') }
        val ipv4 = addresses.firstOrNull { ':' !in it } ?: throw ImportException("WireGuard Address has no IPv4 address")
        val ipv6 = addresses.firstOrNull { ':' in it }
        val dns = list(face["dns"]).filter(::looksLikeIp)
        val allowed = list(peer["allowedips"]).ifEmpty { listOf("0.0.0.0/0", "::/0") }

        return buildJsonObject {
            put("name", name)
            put("type", "wireguard")
            put("server", host)
            put("port", port)
            put("ip", ipv4)
            ipv6?.let { put("ipv6", it) }
            put("private-key", privateKey)
            put("public-key", publicKey)
            peer["presharedkey"]?.let { put("pre-shared-key", it) }
            putJsonArray("allowed-ips") { allowed.forEach { add(JsonPrimitive(it)) } }
            face["mtu"]?.let { put("mtu", number(it, "MTU")) }
            peer["persistentkeepalive"]?.let { put("persistent-keepalive", number(it, "PersistentKeepalive")) }
            reserved(peer["reserved"] ?: face["reserved"])?.let { bytes ->
                putJsonArray("reserved") { bytes.forEach { add(JsonPrimitive(it)) } }
            }
            if (dns.isNotEmpty()) {
                put("remote-dns-resolve", true)
                putJsonArray("dns") { dns.forEach { add(JsonPrimitive(it)) } }
            }
            put("udp", true)
            val amnezia = AMNEZIA_KEYS.mapNotNull { key -> face[key]?.let { key to it } }
            if (amnezia.isNotEmpty()) {
                putJsonObject("amnezia-wg-option") {
                    amnezia.forEach { (key, value) ->
                        if (key in AMNEZIA_NUMBERS) put(key, number(value, key.uppercase())) else put(key, value)
                    }
                }
            }
        }
    }

    private fun sections(text: String): List<Pair<String, Map<String, String>>> {
        val out = mutableListOf<Pair<String, MutableMap<String, String>>>()
        text.lineSequence().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.forEach { line ->
            if (line.startsWith("[") && line.endsWith("]")) {
                out += line.substring(1, line.length - 1).trim().lowercase() to mutableMapOf()
                return@forEach
            }
            val current = out.lastOrNull() ?: throw ImportException("WireGuard file has a key before any section")
            val key = line.substringBefore('=').trim().lowercase()
            if ('=' !in line || key.isEmpty()) throw ImportException("WireGuard line is not key = value: $line")
            val value = line.substringAfter('=').trim()
            // Repeated Address/DNS/AllowedIPs lines add to the list, as wg-quick reads them.
            current.second[key] = current.second[key]?.let { "$it,$value" } ?: value
        }
        return out
    }

    private fun endpointOf(endpoint: String): Pair<String, Int> {
        val match = Regex("^\\[?([^\\]]+?)]?:(\\d{1,5})$").find(endpoint.trim())
            ?: throw ImportException("WireGuard Endpoint must be host:port, not $endpoint")
        val port = match.groupValues[2].toInt()
        if (port !in 1..65535) throw ImportException("WireGuard Endpoint port is out of range: $port")
        return match.groupValues[1] to port
    }

    private fun reserved(value: String?): List<Int>? {
        val parts = list(value)
        if (parts.isEmpty()) return null
        val bytes = parts.map { it.toIntOrNull()?.takeIf { byte -> byte in 0..255 } }
        if (bytes.size != RESERVED_BYTES || bytes.any { it == null }) {
            throw ImportException("WireGuard Reserved must be three numbers 0-255")
        }
        return bytes.filterNotNull()
    }

    private fun list(value: String?): List<String> = value.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun number(value: String, key: String): Long =
        value.trim().toLongOrNull()?.takeIf { it >= 0 } ?: throw ImportException("WireGuard $key must be a non-negative number, not $value")

    private fun looksLikeIp(value: String): Boolean = value.all { it.isDigit() || it == '.' } || ':' in value

    private const val RESERVED_BYTES = 3

    /** AmneziaWG keys as amneziawg-go names them, lower-cased as Concord reads them. */
    private val AMNEZIA_KEYS = listOf(
        "jc", "jmin", "jmax", "s1", "s2", "s3", "s4",
        "h1", "h2", "h3", "h4", "i1", "i2", "i3", "i4", "i5", "j1", "j2", "j3", "itime",
    )
    private val AMNEZIA_NUMBERS = setOf("jc", "jmin", "jmax", "s1", "s2", "s3", "s4", "itime")
}

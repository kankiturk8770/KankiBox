package app.kankibox.ui.screens

import app.kankibox.model.Settings

/** Checks for what users type in settings; each returns null when the value is usable. */
object Validation {
    private val IPV4 = Regex("^((25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1?\\d?\\d)$")
    private val HOST = Regex("^[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?(\\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$")
    private val DNS_SCHEMES = setOf("https", "tls", "quic", "udp", "tcp")
    const val MAX_DNS = 8

    fun dnsList(text: String): List<String> = text.split(',', '\n', ' ').map(String::trim).filter(String::isNotEmpty)

    /** `1.1.1.1`, `[2606:4700::1111]`, `https://host/dns-query`, `tls://host`, `quic://host`, `udp://ip:53`. */
    fun dnsServer(server: String): Boolean {
        if (IPV4.matches(server)) return true
        if (server.startsWith("[") && server.endsWith("]") && ':' in server) return true
        val scheme = server.substringBefore("://", "")
        if (scheme !in DNS_SCHEMES) return false
        val host = server.substringAfter("://").substringBefore('/').substringBefore('#').substringBeforeLast(':').removePrefix("[").removeSuffix("]")
        return host.isNotEmpty() && (IPV4.matches(host) || ':' in host || HOST.matches(host))
    }

    fun dns(text: String, error: String): String? {
        val list = dnsList(text)
        return if (list.isEmpty() || list.size > MAX_DNS || !list.all(::dnsServer)) error else null
    }

    fun mtu(text: String, error: String): String? = if (text.toIntOrNull() in Settings.MIN_MTU..Settings.MAX_MTU) null else error

    fun port(text: String, error: String): String? = if (text.toIntOrNull() in 1024..65535) null else error

    fun timeout(text: String, error: String): String? = if (text.toIntOrNull() in 1000..30000) null else error

    /** Lines or commas, blank ones dropped: domains, ranges, ports. */
    fun items(text: String): List<String> = text.split(',', '\n').map(String::trim).filter(String::isNotEmpty)

    /** One entry per line, blank ones dropped: `name=value` pairs. */
    fun lines(text: String): List<String> = text.lines().map(String::trim).filter(String::isNotEmpty)

    fun count(text: String, max: Int, error: String, min: Int = 0): String? = if (text.toIntOrNull() in min..max) null else error

    /** Empty (the core's default) or an IPv4 range, `198.18.0.1/16`. */
    fun cidr(text: String, error: String): String? {
        if (text.isBlank()) return null
        val (address, bits) = text.trim().split('/').takeIf { it.size == 2 } ?: return error
        return if (IPV4.matches(address) && bits.toIntOrNull() in 1..32) null else error
    }

    /** Empty (the core's default) or an https address. */
    fun https(text: String, error: String): String? =
        if (text.isBlank() || (text.trim().startsWith("https://") && text.trim().length in 12..512 && ' ' !in text.trim())) null else error

    fun host(text: String, error: String): String? = text.trim().let { if (IPV4.matches(it) || HOST.matches(it)) null else error }

    /** Ports or ranges: `443`, `8000-9000`. */
    fun ports(text: String, error: String): String? {
        for (item in items(text)) {
            val ends = item.split('-').map { end -> end.trim().toIntOrNull()?.takeIf { it in 1..MAX_PORT } ?: return error }
            if (ends.size > 2 || ends.first() > ends.last()) return error
        }
        return null
    }

    private const val MAX_PORT = 65535

    fun pairs(text: String, error: String): String? = if (lines(text).all { '=' in it && it.substringBefore('=').isNotBlank() && it.substringAfter('=').isNotBlank() }) null else error

    fun country(text: String, error: String): String? = if (text.isBlank() || text.trim().matches(Regex("^[A-Za-z]{2}$"))) null else error

    fun testUrl(text: String, error: String): String? =
        if ((text.startsWith("https://") || text.startsWith("http://")) && text.length in 12..512 && ' ' !in text) null else error
}

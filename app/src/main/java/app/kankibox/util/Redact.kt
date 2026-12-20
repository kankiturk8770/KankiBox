package app.kankibox.util

/**
 * What leaves the device with the app's words in it (a copied or shared log, a screenshot of the
 * list) has servers, keys and visited sites hidden: enough is kept to tell lines apart and read
 * what went wrong, never enough to find a server or log into one.
 */
object Redact {
    private const val MASK_MIN = 8
    private const val MASK_HEAD = 3
    private const val MASK_TAIL = 4

    /** A server address with its middle hidden: `203.*.*.45:443`, `sub***.com:443`, `[200***8::1]:443`. */
    fun address(server: String, port: Int): String {
        val octets = server.split('.')
        val host = when {
            isIpv4(octets) -> "${octets[0]}.*.*.${octets[3]}"
            server.length <= MASK_MIN -> server
            else -> server.take(MASK_HEAD) + "***" + server.takeLast(MASK_TAIL)
        }
        return if (':' in server && octets.size != 4) "[$host]:$port" else "$host:$port"
    }

    private fun isIpv6(text: String): Boolean {
        val compressed = text.indexOf("::")
        if (compressed != text.lastIndexOf("::")) return false
        return compressed >= 0 || text.split(':').size == IPV6_GROUPS || text.any { it in 'a'..'f' || it in 'A'..'F' }
    }

    private fun isIpv4(octets: List<String>) = octets.size == 4 && octets.all { part -> part.isNotEmpty() && part.length <= 3 && part.all(Char::isDigit) }

    // Order matters: links and keys go first, so their parts are not read as hosts afterwards.
    private val URL = Regex("""\b([a-z][a-z0-9+.-]{1,15})://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val UUID = Regex("""\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b""", RegexOption.IGNORE_CASE)
    private val KEY = Regex("""[A-Za-z0-9+/_-]{32,}={0,2}""")
    // Hex groups and colons; a clock time ("12:04:31") has the shape too, so [isIpv6] decides.
    private val IPV6 = Regex("""(?<![\w:.])(?:[0-9a-f]{0,4}:){2,7}[0-9a-f]{0,4}(?![\w:.])""", RegexOption.IGNORE_CASE)
    private const val IPV6_GROUPS = 8
    private val IPV4 = Regex("""\b(\d{1,3})\.\d{1,3}\.\d{1,3}\.(\d{1,3})\b""")
    private val HOST = Regex("""\b(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,24}\b""", RegexOption.IGNORE_CASE)

    /** Names that look like hosts but are the app's own files and words. */
    private val KEPT_SUFFIXES = setOf("yaml", "json", "dat", "mmdb", "metadb", "db", "txt", "kt", "so", "rs", "conf", "log", "bin")

    /** Secrets shorter than this are not looked for: they would hide plain words. */
    const val MIN_KNOWN = 8

    /**
     * [text] (log lines) with links, keys, ids, addresses and host names hidden. [known] are values
     * the caller knows are secret (a password has no shape to find it by); they go first, longest first.
     */
    fun log(text: String, known: Collection<String> = emptyList()): String {
        var out = known.filter { it.length >= MIN_KNOWN }.distinct().sortedByDescending { it.length }
            .fold(text) { acc, secret -> acc.replace(secret, "<hidden>") }
        out = URL.replace(out) { match -> "${match.groupValues[1]}://<link>" }
        out = UUID.replace(out, "<uuid>")
        out = KEY.replace(out, "<key>")
        out = IPV6.replace(out) { match -> if (isIpv6(match.value)) match.value.substringBefore(':') + ":…" else match.value }
        out = IPV4.replace(out) { match -> "${match.groupValues[1]}.*.*.${match.groupValues[2]}" }
        out = HOST.replace(out) { match ->
            val host = match.value
            if (host.substringAfterLast('.').lowercase() in KEPT_SUFFIXES) host else host.take(MASK_HEAD) + "***." + host.substringAfterLast('.')
        }
        return out
    }
}

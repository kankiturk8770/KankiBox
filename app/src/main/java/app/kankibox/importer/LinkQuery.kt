package app.kankibox.importer

import java.net.URLDecoder

/** The query of a share link, read the same way by every reader the app has. */
internal object LinkQuery {
    /** The query of [line]: what follows the first '?' and comes before the name ('#'). */
    fun rawOf(line: String): String = line.substringBefore('#').substringAfter('?', "")

    /**
     * Keys in lower case, values percent-decoded with a literal '+' kept (keys and passwords are
     * base64). The first value of a repeated key wins, as in v2rayNG and the core. A value that is
     * not valid percent-encoding is an [ImportException] naming [what].
     */
    fun parse(raw: String?, what: String): Map<String, String> = read(raw) { decode(it, what) }

    /** [parse] for links the core has already read: a value that is not valid percent-encoding is kept as written. */
    fun parseLenient(raw: String?): Map<String, String> = read(raw, ::lenient)

    private inline fun read(raw: String?, decode: (String) -> String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        raw.orEmpty().split('&').filter { '=' in it }.forEach { pair ->
            val key = pair.substringBefore('=').lowercase()
            if (key !in out) out[key] = decode(pair.substringAfter('='))
        }
        return out
    }

    fun decode(value: String, what: String): String = try {
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    } catch (error: IllegalArgumentException) {
        throw ImportException("$what link is malformed: ${error.message}")
    }

    /** Names are often written raw (`50% off`); one that is not valid percent-encoding is kept as written, as the core does. */
    fun lenient(value: String): String = try {
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    } catch (notEncoded: IllegalArgumentException) {
        value
    }
}

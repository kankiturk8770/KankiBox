package app.kankibox.importer

import java.util.Base64

/** Normalizing pasted or downloaded text before it is parsed. */
object ShareText {
    /** The most text accepted from the clipboard, a file or a subscription. */
    const val MAX_BYTES = 8 * 1024 * 1024

    private val invisible = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]")
    private val base64Body = Regex("^[A-Za-z0-9+/=_\\-\\s]+$")

    /** Removes invisible marks that messengers insert, and unifies line ends. */
    fun clean(text: String): String = text.replace(invisible, "").replace("\r\n", "\n").replace('\r', '\n').trim()

    /**
     * Decodes a body that is base64 as a whole (the v2rayN subscription format) and returns its
     * text, or null when the body is not base64 text.
     */
    fun decodeBase64Body(text: String): String? {
        val compact = text.filterNot { it.isWhitespace() }
        if (compact.length < MIN_BASE64 || !base64Body.matches(text) || compact.contains("://")) return null
        val decoded = decodeBase64(compact) ?: return null
        // Panels end the lines inside the base64 with CRLF as often as with LF.
        val body = clean(decoded.decodeToString())
        // A real body decodes to readable text; random base64 decodes to control bytes.
        val readable = body.count { it == '\n' || it == '\t' || !it.isISOControl() }
        return body.takeIf { readable == body.length && body.isNotEmpty() }
    }

    /** Standard or URL-safe base64, with or without padding; null when it is neither. */
    fun decodeBase64(value: String): ByteArray? {
        val compact = value.filterNot { it.isWhitespace() }.trimEnd('=')
        if (compact.isEmpty()) return null
        val padded = compact + "=".repeat((4 - compact.length % 4) % 4)
        val decoder = if (compact.any { it == '-' || it == '_' }) Base64.getUrlDecoder() else Base64.getDecoder()
        return try {
            decoder.decode(padded)
        } catch (error: IllegalArgumentException) {
            null
        }
    }

    fun lines(text: String): List<String> = text.lines().map { it.trim() }.filter { it.isNotEmpty() }

    private const val MIN_BASE64 = 16

    /** Reads at most [MAX_BYTES] from [input]; more is refused, never cut. */
    fun readCapped(input: java.io.InputStream): String {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (out.size() + n > MAX_BYTES) throw ImportException("The file is too large to import")
            out.write(buffer, 0, n)
        }
        return out.toByteArray().decodeToString()
    }

    private const val BUFFER_BYTES = 16 * 1024
}

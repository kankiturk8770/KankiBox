package app.kankibox.importer

import app.kankibox.model.Subscription
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** One downloaded subscription: its body and what its headers said. */
data class FetchedSubscription(val body: String, val title: String?, val usage: Subscription.Usage?, val updateHours: Int?)

/** Downloads subscription bodies with strict limits: https only, timeouts, a size cap, few redirects. */
class SubscriptionFetcher(private val userAgent: String) {
    fun fetch(url: String): FetchedSubscription {
        var target = validate(url)
        repeat(MAX_REDIRECTS + 1) {
            val connection = target.openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                connection.readTimeout = READ_TIMEOUT_MS
                connection.setRequestProperty("User-Agent", userAgent)
                connection.setRequestProperty("Accept", "*/*")
                val code = connection.responseCode
                if (code in 300..399) {
                    val next = connection.getHeaderField("Location") ?: throw ImportException("The server redirected without a location")
                    target = validate(URL(target, next).toString())
                    return@repeat
                }
                if (code !in 200..299) throw ImportException("The server answered HTTP $code")
                return FetchedSubscription(
                    body = readCapped(connection),
                    title = connection.getHeaderField("profile-title")?.let(::decodeTitle),
                    usage = connection.getHeaderField("subscription-userinfo")?.let(::parseUsage),
                    updateHours = connection.getHeaderField("profile-update-interval")?.trim()?.toIntOrNull()?.takeIf { it in 1..MAX_UPDATE_HOURS },
                )
            } catch (error: IOException) {
                throw ImportException("Could not download the subscription: ${error.message ?: error.javaClass.simpleName}")
            } finally {
                connection.disconnect()
            }
        }
        throw ImportException("Too many redirects")
    }

    private fun readCapped(connection: HttpURLConnection): String {
        if (connection.contentLengthLong > ShareText.MAX_BYTES) throw ImportException("The subscription is too large")
        return connection.inputStream.use(ShareText::readCapped)
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val MAX_REDIRECTS = 5
        const val MAX_UPDATE_HOURS = 24 * 30
        const val MAX_URL = 4096

        fun validate(url: String): URL {
            val trimmed = url.trim()
            if (trimmed.length > MAX_URL) throw ImportException("The link is too long")
            val uri = try {
                URI(trimmed)
            } catch (error: java.net.URISyntaxException) {
                throw ImportException("This is not a valid link")
            }
            val scheme = uri.scheme?.lowercase()
            if (scheme == "http") throw ImportException("Plain http:// subscriptions are not secure; ask for an https:// link")
            if (scheme != "https") throw ImportException("Subscription links must start with https://")
            if (uri.host.isNullOrEmpty()) throw ImportException("The link has no host")
            return uri.toURL()
        }

        fun isSubscriptionUrl(text: String): Boolean {
            val line = text.trim()
            return '\n' !in line && ' ' !in line && (line.startsWith("https://", ignoreCase = true) || line.startsWith("http://", ignoreCase = true))
        }

        /** `upload=1; download=2; total=3; expire=4`, as panels send it. Unknown fields are ignored. */
        fun parseUsage(header: String): Subscription.Usage? {
            val fields = header.split(';').mapNotNull { part ->
                val (key, value) = part.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
                key.trim().lowercase() to (value.trim().toDoubleOrNull()?.toLong() ?: return@mapNotNull null)
            }.toMap()
            if (fields.isEmpty()) return null
            return Subscription.Usage(fields["upload"] ?: 0, fields["download"] ?: 0, fields["total"] ?: 0, fields["expire"] ?: 0)
        }

        /** Plain text, or `base64:<text>` as some panels send it. */
        fun decodeTitle(header: String): String? {
            val value = header.trim()
            val text = if (value.startsWith("base64:", ignoreCase = true)) {
                ShareText.decodeBase64(value.substring(7))?.decodeToString() ?: return null
            } else {
                value
            }
            return text.trim().take(64).ifEmpty { null }
        }
    }
}

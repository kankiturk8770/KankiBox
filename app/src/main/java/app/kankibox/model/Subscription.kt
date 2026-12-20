package app.kankibox.model

import java.net.URLDecoder
import kotlinx.serialization.Serializable

/**
 * A subscription link and what its last fetch reported, or a Clash profile imported from a file or
 * pasted text ([url] empty: nothing to update from).
 *
 * [profile] is the Clash profile's own groups and rules, when it came with them; [useProfile] runs
 * its servers through them, and [picks] are the user's choices in its select groups.
 */
@Serializable
data class Subscription(
    val id: String,
    val name: String,
    val url: String,
    val autoUpdateHours: Int = DEFAULT_UPDATE_HOURS,
    val updatedAt: Long = 0,
    val lastError: String? = null,
    val usage: Usage? = null,
    val profile: ClashProfile? = null,
    val useProfile: Boolean = true,
    val picks: Map<String, String> = emptyMap(),
) {
    val isLocal: Boolean get() = url.isEmpty()

    /** The profile its servers run under, when there is one and it is on. */
    val activeProfile: ClashProfile? get() = profile?.takeIf { useProfile }

    /** The `subscription-userinfo` header: bytes and the expiry in epoch seconds (0 when none). */
    @Serializable
    data class Usage(val upload: Long, val download: Long, val total: Long, val expire: Long)

    companion object {
        const val DEFAULT_UPDATE_HOURS = 12
        const val MAX_NAME = 64
        private val AUTO_NAME = Regex("sub-(\\d{1,6})")

        /**
         * A new subscription's name: the one given; else the link's `#name`; else `sub-N`, one past
         * the highest `sub-N` already in [existing].
         */
        fun nameFor(given: String, url: String, existing: Collection<String>): String {
            clean(given)?.let { return it }
            fragmentName(url)?.let { return it }
            val next = existing.mapNotNull { AUTO_NAME.matchEntire(it)?.groupValues?.get(1)?.toInt() }.maxOrNull()?.plus(1) ?: 1
            return "sub-$next"
        }

        /** The percent-decoded `#name` at the end of a link, when it has one. */
        fun fragmentName(url: String): String? {
            val raw = url.trim().substringAfter('#', "")
            if (raw.isBlank()) return null
            val decoded = try {
                URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
            } catch (_: IllegalArgumentException) {
                raw // A stray `%` is part of the name.
            }
            return clean(decoded)
        }

        /** The link as fetched: a `#name` names the subscription and is never part of the request. */
        fun withoutFragment(url: String): String = url.trim().substringBefore('#')

        private fun clean(name: String): String? = name.filterNot(Char::isISOControl).trim().take(MAX_NAME).ifEmpty { null }
    }
}

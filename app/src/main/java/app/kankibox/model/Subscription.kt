package app.kankibox.model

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
    }
}

package app.kankibox.model

import kotlinx.serialization.Serializable

/** A subscription link and what its last fetch reported. */
@Serializable
data class Subscription(
    val id: String,
    val name: String,
    val url: String,
    val autoUpdateHours: Int = DEFAULT_UPDATE_HOURS,
    val updatedAt: Long = 0,
    val lastError: String? = null,
    val usage: Usage? = null,
) {
    /** The `subscription-userinfo` header: bytes and the expiry in epoch seconds (0 when none). */
    @Serializable
    data class Usage(val upload: Long, val download: Long, val total: Long, val expire: Long)

    companion object {
        const val DEFAULT_UPDATE_HOURS = 12
    }
}

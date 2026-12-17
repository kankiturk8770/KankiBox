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

    /** True while the name is still the one the link gave it; older versions kept `host:port`. */
    val hasDefaultName: Boolean get() = name == domainOf(url) || name == authorityOf(url)

    /** The name to show: a default name is the bare domain, never the port, path or token. */
    val label: String get() = if (hasDefaultName) domainOf(url) else name

    companion object {
        const val DEFAULT_UPDATE_HOURS = 12
        private const val FALLBACK_NAME = "Subscription"

        /** The host of [url] without user info, port, path or query; IPv6 keeps its brackets. */
        fun domainOf(url: String): String {
            val authority = authorityOf(url)
            val host = if (authority.startsWith('[')) authority.substringBefore(']') + "]" else authority.substringBefore(':')
            return host.ifEmpty { FALLBACK_NAME }
        }

        private fun authorityOf(url: String): String =
            url.trim().substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
    }
}

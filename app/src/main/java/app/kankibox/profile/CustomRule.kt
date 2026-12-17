package app.kankibox.profile

/**
 * Checks a user's own routing rule before it reaches the profile: `TYPE,VALUE,TARGET[,no-resolve]`
 * with a known matcher and a target that exists in every profile.
 */
object CustomRule {
    private val TYPES = setOf(
        "DOMAIN", "DOMAIN-SUFFIX", "DOMAIN-KEYWORD", "DOMAIN-REGEX", "GEOSITE", "GEOIP", "IP-CIDR", "IP-CIDR6",
        "IP-ASN", "SRC-IP-CIDR", "DST-PORT", "SRC-PORT", "NETWORK", "PROCESS-NAME",
    )
    private val TARGETS = setOf("DIRECT", "REJECT", "REJECT-DROP", RuntimeProfile.PROXY)
    const val MAX_LENGTH = 512

    /** The rule in canonical form, or null when it is not one this app can route. */
    fun normalize(line: String): String? {
        if (line.length > MAX_LENGTH) return null
        val parts = line.split(',').map(String::trim)
        if (parts.size !in 3..4) return null
        val type = parts[0].uppercase()
        val target = parts[2].uppercase()
        val value = parts[1]
        if (type !in TYPES || target !in TARGETS || value.isEmpty() || value.any { it.isWhitespace() }) return null
        if (parts.size == 4 && !parts[3].equals("no-resolve", ignoreCase = true)) return null
        return listOfNotNull(type, value, target, parts.getOrNull(3)?.lowercase()).joinToString(",")
    }
}

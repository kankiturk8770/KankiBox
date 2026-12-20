package app.kankibox.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * The core's own options the user can change (Concord `schema/config-schema.json`, top level,
 * `dns`, `sniffer`, `ntp`, `geox-url`, `profile`), each written into the running profile as the
 * core names it. Defaults are what KankiBox wrote before they could be changed, so a saved state
 * from an older version runs the same. An empty text or 0 leaves the core's own default.
 * Everything else the core reads goes in [override].
 */
@Serializable
data class CoreOptions(
    // General
    val unifiedDelay: Boolean = true,
    val tcpConcurrent: Boolean = true,
    val keepAliveIntervalS: Int = 0,
    val keepAliveIdleS: Int = 0,
    val disableKeepAlive: Boolean = false,
    val globalUa: String = "",
    // DNS
    val fakeIpRange: String = "",
    val fakeIpFilterMode: FakeIpFilterMode = FakeIpFilterMode.BLACKLIST,
    /** Domains added to KankiBox's own fake-IP filter (or, in whitelist mode, the only ones given fake IPs). */
    val fakeIpFilter: List<String> = emptyList(),
    val useHosts: Boolean = true,
    val useSystemHosts: Boolean = true,
    val preferH3: Boolean = false,
    val cacheAlgorithm: String = "",
    /** `domain=address[,address]` lines: answers the DNS gives without asking. */
    val hosts: List<String> = emptyList(),
    /** `pattern=server[,server]` lines: domains resolved by their own servers. */
    val nameserverPolicy: List<String> = emptyList(),
    val fallbackDns: List<String> = emptyList(),
    val fallbackGeoip: Boolean = true,
    val fallbackGeoipCode: String = "IR",
    val fallbackIpcidr: List<String> = emptyList(),
    val fallbackDomain: List<String> = emptyList(),
    // Sniffer
    val overrideDestination: Boolean = true,
    val forceDnsMapping: Boolean = true,
    val parsePureIp: Boolean = true,
    val sniffHttpPorts: List<String> = listOf("80", "8080-8880"),
    val sniffTlsPorts: List<String> = listOf("443", "8443"),
    val sniffQuicPorts: List<String> = listOf("443", "8443"),
    val sniffForceDomains: List<String> = emptyList(),
    val sniffSkipDomains: List<String> = emptyList(),
    // NTP: the core's own clock, for protocols that check time (VMess, TUIC, ShadowTLS)
    val ntp: Boolean = false,
    val ntpServer: String = "time.apple.com",
    val ntpPort: Int = 123,
    val ntpIntervalMin: Int = 30,
    // Geo data
    val geoMmdbUrl: String = "",
    val geoAsnUrl: String = "",
    val geoSiteUrl: String = "",
    val geoAutoUpdate: Boolean = false,
    val geoUpdateHours: Int = 24,
    // Cache
    val storeFakeIp: Boolean = false,
    /** Any other core option, merged over the profile; KankiBox's own keys are refused (`CoreOverride`). */
    val override: JsonObject = JsonObject(emptyMap()),
) {
    companion object {
        val CACHE_ALGORITHMS = listOf("", "lru", "arc")
        const val MAX_KEEPALIVE_S = 86_400
        const val MAX_NTP_INTERVAL_MIN = 1_440
        const val MAX_GEO_HOURS = 720
    }
}

enum class FakeIpFilterMode { BLACKLIST, WHITELIST }

package app.kankibox.model

import kotlinx.serialization.Serializable

enum class RoutingMode { RULE, GLOBAL, DIRECT }

enum class DnsMode { FAKE_IP, REAL_IP }

enum class PerAppMode { OFF, ONLY_SELECTED, BYPASS_SELECTED }

enum class Language { SYSTEM, FA, EN }

/** Every user setting. Defaults are what works best in Iran with no setup. */
@Serializable
data class Settings(
    val routing: RoutingMode = RoutingMode.RULE,
    val iranDirect: Boolean = true,
    val blockAds: Boolean = false,
    val customRules: List<String> = emptyList(),
    val dnsMode: DnsMode = DnsMode.FAKE_IP,
    val remoteDns: List<String> = listOf("https://1.1.1.1/dns-query", "https://8.8.8.8/dns-query"),
    val directDns: List<String> = listOf("78.157.42.100", "1.1.1.1"),
    val ipv6: Boolean = false,
    val mtu: Int = DEFAULT_MTU,
    val perAppMode: PerAppMode = PerAppMode.OFF,
    val perAppPackages: Set<String> = emptySet(),
    val localProxy: Boolean = false,
    val localProxyPort: Int = DEFAULT_PROXY_PORT,
    val allowLan: Boolean = false,
    val sniffing: Boolean = true,
    val testUrl: String = DEFAULT_TEST_URL,
    val delayTimeoutMs: Int = DEFAULT_DELAY_TIMEOUT_MS,
    val logLevel: String = "warning",
    val autoUpdateSubscriptions: Boolean = true,
    val language: Language = Language.SYSTEM,
    val selectedNodeId: String? = null,
    val autoSelect: Boolean = false,
    /** The core's own options; see [CoreOptions]. */
    val core: CoreOptions = CoreOptions(),
) {
    companion object {
        const val DEFAULT_MTU = 9000
        const val MIN_MTU = 1280
        const val MAX_MTU = 65535
        const val DEFAULT_PROXY_PORT = 10808
        const val DEFAULT_DELAY_TIMEOUT_MS = 5000
        const val DEFAULT_TEST_URL = "https://www.gstatic.com/generate_204"
        val LOG_LEVELS = listOf("debug", "info", "warning", "error", "silent")
    }
}

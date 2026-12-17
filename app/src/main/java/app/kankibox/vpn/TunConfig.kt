package app.kankibox.vpn

import app.kankibox.model.PerAppMode
import app.kankibox.model.Settings

/**
 * What the VpnService builder gets, kept apart from Android so it can be checked in unit tests.
 * IPv6 is always routed into the tunnel, even when off in settings, so it can never leak around it.
 */
data class TunConfig(
    val mtu: Int,
    val addresses: List<Pair<String, Int>>,
    val routes: List<Pair<String, Int>>,
    val dnsServers: List<String>,
    val allowed: Set<String>,
    val disallowed: Set<String>,
) {
    /** The addresses as the core's `tun.start` takes them. */
    val coreAddresses: List<String> get() = addresses.map { (address, prefix) -> "$address/$prefix" }

    companion object {
        const val IPV4 = "198.18.0.1"
        const val IPV4_PREFIX = 30
        const val IPV6 = "fdfe:dcba:9876::1"
        const val IPV6_PREFIX = 126
        const val DNS4 = "198.18.0.2"
        const val DNS6 = "fdfe:dcba:9876::2"

        /** Every DNS query, to any server, is answered by the core: no DNS leaks. */
        val CORE_DNS = listOf("0.0.0.0")

        fun from(settings: Settings, ownPackage: String): TunConfig = TunConfig(
            mtu = settings.mtu.coerceIn(Settings.MIN_MTU, Settings.MAX_MTU),
            addresses = listOf(IPV4 to IPV4_PREFIX, IPV6 to IPV6_PREFIX),
            routes = listOf("0.0.0.0" to 0, "::" to 0),
            dnsServers = listOf(DNS4, DNS6),
            allowed = if (settings.perAppMode == PerAppMode.ONLY_SELECTED) settings.perAppPackages + ownPackage else emptySet(),
            disallowed = if (settings.perAppMode == PerAppMode.BYPASS_SELECTED) settings.perAppPackages - ownPackage else emptySet(),
        )
    }
}

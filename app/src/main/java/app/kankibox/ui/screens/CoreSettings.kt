package app.kankibox.ui.screens

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.model.CoreOptions
import app.kankibox.model.FakeIpFilterMode
import app.kankibox.profile.CoreOverride
import app.kankibox.profile.OverrideException
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.components.ChoiceRow
import app.kankibox.ui.components.EditRow
import app.kankibox.ui.components.ExpandableSection
import app.kankibox.ui.components.SwitchRow
import app.kankibox.ui.components.ltr

/**
 * The core's own options, in sections that start closed: every change is read by the core before
 * it is saved (`MainViewModel.updateCoreOptions`), so the settings never hold a profile it refuses.
 */
@Composable
fun CoreSettings(model: MainViewModel, core: CoreOptions) {
    val update: ((CoreOptions) -> CoreOptions) -> Unit = { transform -> model.updateCoreOptions(transform) }
    ExpandableSection(stringResource(R.string.section_core), expandedAtFirst = false) { General(core, update) }
    ExpandableSection(stringResource(R.string.section_dns_advanced), expandedAtFirst = false) { Dns(core, update) }
    ExpandableSection(stringResource(R.string.section_sniffer), expandedAtFirst = false) { Sniffer(core, update) }
    ExpandableSection(stringResource(R.string.section_ntp), expandedAtFirst = false) { Ntp(core, update) }
    ExpandableSection(stringResource(R.string.section_override), expandedAtFirst = false) { Override(model, core) }
}

private typealias Update = ((CoreOptions) -> CoreOptions) -> Unit

@Composable
private fun General(core: CoreOptions, update: Update) {
    SwitchRow(stringResource(R.string.unified_delay), stringResource(R.string.unified_delay_hint), core.unifiedDelay) { on -> update { it.copy(unifiedDelay = on) } }
    SwitchRow(stringResource(R.string.tcp_concurrent), stringResource(R.string.tcp_concurrent_hint), core.tcpConcurrent) { on -> update { it.copy(tcpConcurrent = on) } }
    SwitchRow(stringResource(R.string.disable_keep_alive), null, core.disableKeepAlive) { on -> update { it.copy(disableKeepAlive = on) } }
    if (!core.disableKeepAlive) {
        SecondsRow(stringResource(R.string.keep_alive_interval), core.keepAliveIntervalS) { s -> update { it.copy(keepAliveIntervalS = s) } }
        SecondsRow(stringResource(R.string.keep_alive_idle), core.keepAliveIdleS) { s -> update { it.copy(keepAliveIdleS = s) } }
    }
    TextRow(stringResource(R.string.global_ua), core.globalUa, validate = { null }) { ua -> update { it.copy(globalUa = ua) } }
}

@Composable
private fun Dns(core: CoreOptions, update: Update) {
    val cidrError = stringResource(R.string.invalid_cidr)
    TextRow(stringResource(R.string.fake_ip_range), core.fakeIpRange, validate = { Validation.cidr(it, cidrError) }) { range -> update { it.copy(fakeIpRange = range) } }
    ChoiceRow(
        stringResource(R.string.fake_ip_filter_mode), FakeIpFilterMode.entries, core.fakeIpFilterMode,
        { stringResource(if (it == FakeIpFilterMode.BLACKLIST) R.string.filter_blacklist else R.string.filter_whitelist) },
    ) { mode -> update { it.copy(fakeIpFilterMode = mode) } }
    ListRow(stringResource(R.string.fake_ip_filter), core.fakeIpFilter) { list -> update { it.copy(fakeIpFilter = list) } }
    SwitchRow(stringResource(R.string.store_fake_ip), null, core.storeFakeIp) { on -> update { it.copy(storeFakeIp = on) } }
    SwitchRow(stringResource(R.string.use_hosts), null, core.useHosts) { on -> update { it.copy(useHosts = on) } }
    SwitchRow(stringResource(R.string.use_system_hosts), null, core.useSystemHosts) { on -> update { it.copy(useSystemHosts = on) } }
    PairsRow(stringResource(R.string.hosts), stringResource(R.string.hosts_hint), core.hosts) { lines -> update { it.copy(hosts = lines) } }
    PairsRow(stringResource(R.string.nameserver_policy), stringResource(R.string.nameserver_policy_hint), core.nameserverPolicy) { lines -> update { it.copy(nameserverPolicy = lines) } }
    SwitchRow(stringResource(R.string.prefer_h3), null, core.preferH3) { on -> update { it.copy(preferH3 = on) } }
    ChoiceRow(stringResource(R.string.cache_algorithm), CoreOptions.CACHE_ALGORITHMS, core.cacheAlgorithm, { it.ifEmpty { stringResource(R.string.core_default) } }) { algorithm ->
        update { it.copy(cacheAlgorithm = algorithm) }
    }
    val dnsError = stringResource(R.string.invalid_dns)
    EditRow(
        stringResource(R.string.fallback_dns), core.fallbackDns.joinToString("\n"), listSummary(core.fallbackDns), multiline = true,
        validate = { if (it.isBlank()) null else Validation.dns(it, dnsError) },
    ) { text -> update { it.copy(fallbackDns = Validation.dnsList(text)) } }
    if (core.fallbackDns.isNotEmpty()) {
        SwitchRow(stringResource(R.string.fallback_geoip), null, core.fallbackGeoip) { on -> update { it.copy(fallbackGeoip = on) } }
        val countryError = stringResource(R.string.invalid_country)
        if (core.fallbackGeoip) {
            TextRow(stringResource(R.string.fallback_geoip_code), core.fallbackGeoipCode, validate = { Validation.country(it, countryError) }) { code ->
                update { it.copy(fallbackGeoipCode = code.uppercase()) }
            }
        }
        ListRow(stringResource(R.string.fallback_ipcidr), core.fallbackIpcidr) { list -> update { it.copy(fallbackIpcidr = list) } }
        ListRow(stringResource(R.string.fallback_domain), core.fallbackDomain) { list -> update { it.copy(fallbackDomain = list) } }
    }
}

@Composable
private fun Sniffer(core: CoreOptions, update: Update) {
    SwitchRow(stringResource(R.string.override_destination), null, core.overrideDestination) { on -> update { it.copy(overrideDestination = on) } }
    SwitchRow(stringResource(R.string.force_dns_mapping), null, core.forceDnsMapping) { on -> update { it.copy(forceDnsMapping = on) } }
    SwitchRow(stringResource(R.string.parse_pure_ip), null, core.parsePureIp) { on -> update { it.copy(parsePureIp = on) } }
    PortsRow(stringResource(R.string.sniff_http_ports), core.sniffHttpPorts) { ports -> update { it.copy(sniffHttpPorts = ports) } }
    PortsRow(stringResource(R.string.sniff_tls_ports), core.sniffTlsPorts) { ports -> update { it.copy(sniffTlsPorts = ports) } }
    PortsRow(stringResource(R.string.sniff_quic_ports), core.sniffQuicPorts) { ports -> update { it.copy(sniffQuicPorts = ports) } }
    ListRow(stringResource(R.string.sniff_force_domains), core.sniffForceDomains) { list -> update { it.copy(sniffForceDomains = list) } }
    ListRow(stringResource(R.string.sniff_skip_domains), core.sniffSkipDomains) { list -> update { it.copy(sniffSkipDomains = list) } }
}

@Composable
private fun Ntp(core: CoreOptions, update: Update) {
    SwitchRow(stringResource(R.string.ntp), stringResource(R.string.ntp_hint), core.ntp) { on -> update { it.copy(ntp = on) } }
    if (!core.ntp) return
    val hostError = stringResource(R.string.invalid_host)
    TextRow(stringResource(R.string.ntp_server), core.ntpServer, validate = { Validation.host(it, hostError) }) { host -> update { it.copy(ntpServer = host) } }
    val portError = stringResource(R.string.invalid_range_min, MAX_PORT)
    EditRow(stringResource(R.string.ntp_port), core.ntpPort.toString(), number = true, validate = { Validation.count(it, MAX_PORT, portError, min = 1) }) { text ->
        update { it.copy(ntpPort = text.toInt()) }
    }
    val intervalError = stringResource(R.string.invalid_range_min, CoreOptions.MAX_NTP_INTERVAL_MIN)
    EditRow(
        stringResource(R.string.ntp_interval), core.ntpIntervalMin.toString(), stringResource(R.string.minutes_value, core.ntpIntervalMin), number = true,
        validate = { Validation.count(it, CoreOptions.MAX_NTP_INTERVAL_MIN, intervalError, min = 1) },
    ) { text -> update { it.copy(ntpIntervalMin = text.toInt()) } }
}

/** Where the geo databases come from and how often the core refreshes them; under the geo files in settings. */
@Composable
fun GeoSources(model: MainViewModel, core: CoreOptions) {
    val update: Update = { transform -> model.updateCoreOptions(transform) }
    val urlError = stringResource(R.string.invalid_https)
    TextRow(stringResource(R.string.geo_mmdb_url), core.geoMmdbUrl, validate = { Validation.https(it, urlError) }) { url -> update { it.copy(geoMmdbUrl = url) } }
    TextRow(stringResource(R.string.geo_site_url), core.geoSiteUrl, validate = { Validation.https(it, urlError) }) { url -> update { it.copy(geoSiteUrl = url) } }
    TextRow(stringResource(R.string.geo_asn_url), core.geoAsnUrl, validate = { Validation.https(it, urlError) }) { url -> update { it.copy(geoAsnUrl = url) } }
    SwitchRow(stringResource(R.string.geo_auto_update), null, core.geoAutoUpdate) { on -> update { it.copy(geoAutoUpdate = on) } }
    if (core.geoAutoUpdate) {
        val hoursError = stringResource(R.string.invalid_range_min, CoreOptions.MAX_GEO_HOURS)
        EditRow(
            stringResource(R.string.geo_update_interval), core.geoUpdateHours.toString(), stringResource(R.string.hours_value, core.geoUpdateHours), number = true,
            validate = { Validation.count(it, CoreOptions.MAX_GEO_HOURS, hoursError, min = 1) },
        ) { text -> update { it.copy(geoUpdateHours = text.toInt()) } }
    }
}

@Composable
private fun Override(model: MainViewModel, core: CoreOptions) {
    Text(
        stringResource(R.string.override_hint, CoreOverride.PROTECTED.sorted().joinToString(", ") + ", " + CoreOverride.PROTECTED_DNS.joinToString(", ") { "dns.$it" }),
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val summary = if (core.override.isEmpty()) stringResource(R.string.none_set) else pluralStringResource(R.plurals.override_count, core.override.size, core.override.size)
    EditRow(
        stringResource(R.string.override), CoreOverride.text(core.override), summary, multiline = true,
        validate = { text ->
            try {
                CoreOverride.parse(text)
                null
            } catch (error: OverrideException) {
                error.message
            }
        },
    ) { text -> model.saveCoreOverride(text) {} }
}

@Composable
private fun SecondsRow(title: String, value: Int, onSave: (Int) -> Unit) {
    val error = stringResource(R.string.invalid_range, CoreOptions.MAX_KEEPALIVE_S)
    EditRow(
        title, value.toString(), if (value == 0) stringResource(R.string.core_default) else stringResource(R.string.seconds_value, value), number = true,
        validate = { Validation.count(it, CoreOptions.MAX_KEEPALIVE_S, error) },
    ) { text -> onSave(text.toInt()) }
}

/** A text option where empty means the core's default. */
@Composable
private fun TextRow(title: String, value: String, validate: (String) -> String?, onSave: (String) -> Unit) {
    EditRow(title, value, if (value.isBlank()) stringResource(R.string.core_default) else ltr(value), validate = validate) { text -> onSave(text.trim()) }
}

@Composable
private fun ListRow(title: String, value: List<String>, onSave: (List<String>) -> Unit) {
    EditRow(title, value.joinToString("\n"), listSummary(value), multiline = true, validate = { null }) { text -> onSave(Validation.items(text)) }
}

@Composable
private fun PortsRow(title: String, value: List<String>, onSave: (List<String>) -> Unit) {
    val error = stringResource(R.string.invalid_ports)
    EditRow(title, value.joinToString(", "), listSummary(value), validate = { Validation.ports(it, error) }) { text -> onSave(Validation.items(text)) }
}

/** `name=value` lines, as the hosts and the DNS by domain take them. */
@Composable
private fun PairsRow(title: String, hint: String, value: List<String>, onSave: (List<String>) -> Unit) {
    val error = stringResource(R.string.invalid_pairs)
    EditRow(title, value.joinToString("\n"), if (value.isEmpty()) hint else listSummary(value), multiline = true, validate = { Validation.pairs(it, error) }) { text ->
        onSave(Validation.lines(text))
    }
}

@Composable
private fun listSummary(value: List<String>): String = if (value.isEmpty()) stringResource(R.string.none_set) else ltr(value.joinToString(", "))

private const val MAX_PORT = 65535

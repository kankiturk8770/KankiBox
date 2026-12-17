package app.kankibox.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.kankibox.BuildConfig
import app.kankibox.R
import app.kankibox.model.DnsMode
import app.kankibox.model.Language
import app.kankibox.model.PerAppMode
import app.kankibox.model.RoutingMode
import app.kankibox.model.Settings
import app.kankibox.ui.LanguagePrefs
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.Page
import app.kankibox.ui.components.ChoiceRow
import app.kankibox.ui.components.EditRow
import app.kankibox.ui.components.GlassCard
import app.kankibox.ui.components.RowDivider
import app.kankibox.ui.components.SectionTitle
import app.kankibox.ui.components.SettingRow
import app.kankibox.ui.components.SwitchRow
import app.kankibox.ui.components.tabBarClearance
import app.kankibox.ui.label

@Composable
fun SettingsScreen(model: MainViewModel, open: (Page) -> Unit, onLanguage: (Language) -> Unit) {
    val app by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    val s = app.settings
    val update = model::updateSettings
    val context = LocalContext.current
    var language by remember { mutableStateOf(LanguagePrefs.load(context)) }
    val geo = remember(busy) { model.geoFiles() }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = tabBarClearance())) {
        Text(stringResource(R.string.tab_settings), Modifier.padding(start = 4.dp, top = 12.dp), style = MaterialTheme.typography.headlineMedium)

        SectionTitle(stringResource(R.string.section_routing))
        GlassCard(Modifier.fillMaxWidth(), padding = 0.dp) {
            ChoiceRow(stringResource(R.string.routing_mode), RoutingMode.entries, s.routing, { stringResource(it.label) }) { mode -> update { it.copy(routing = mode) } }
            RowDivider()
            SwitchRow(stringResource(R.string.iran_direct), stringResource(R.string.iran_direct_hint), s.iranDirect) { on -> update { it.copy(iranDirect = on) } }
            RowDivider()
            SwitchRow(stringResource(R.string.block_ads), stringResource(if (geo.geosite) R.string.block_ads_hint else R.string.needs_geosite), s.blockAds, enabled = geo.geosite || s.blockAds) { on ->
                update { it.copy(blockAds = on) }
            }
            RowDivider()
            SettingRow(stringResource(R.string.custom_rules), pluralStringResource(R.plurals.custom_rules_count, s.customRules.size, s.customRules.size), onClick = { open(Page.RULES) })
        }

        SectionTitle(stringResource(R.string.section_dns))
        GlassCard(Modifier.fillMaxWidth(), padding = 0.dp) {
            ChoiceRow(stringResource(R.string.dns_mode), DnsMode.entries, s.dnsMode, { stringResource(if (it == DnsMode.FAKE_IP) R.string.dns_fake_ip else R.string.dns_real_ip) }) { mode ->
                update { it.copy(dnsMode = mode) }
            }
            RowDivider()
            val dnsError = stringResource(R.string.invalid_dns)
            EditRow(stringResource(R.string.remote_dns), s.remoteDns.joinToString("\n"), s.remoteDns.joinToString(", "), multiline = true, validate = { Validation.dns(it, dnsError) }) { text ->
                update { it.copy(remoteDns = Validation.dnsList(text)) }
            }
            RowDivider()
            EditRow(stringResource(R.string.direct_dns), s.directDns.joinToString("\n"), s.directDns.joinToString(", "), multiline = true, validate = { Validation.dns(it, dnsError) }) { text ->
                update { it.copy(directDns = Validation.dnsList(text)) }
            }
        }

        SectionTitle(stringResource(R.string.section_connection))
        GlassCard(Modifier.fillMaxWidth(), padding = 0.dp) {
            SwitchRow(stringResource(R.string.ipv6), stringResource(R.string.ipv6_hint), s.ipv6) { on -> update { it.copy(ipv6 = on) } }
            RowDivider()
            SwitchRow(stringResource(R.string.sniffing), stringResource(R.string.sniffing_hint), s.sniffing) { on -> update { it.copy(sniffing = on) } }
            RowDivider()
            val mtuError = stringResource(R.string.invalid_mtu, Settings.MIN_MTU, Settings.MAX_MTU)
            EditRow(stringResource(R.string.mtu), s.mtu.toString(), number = true, validate = { Validation.mtu(it, mtuError) }) { text ->
                update { it.copy(mtu = text.toInt()) }
            }
            RowDivider()
            SettingRow(stringResource(R.string.per_app), stringResource(perAppLabel(s.perAppMode)), onClick = { open(Page.PER_APP) })
        }

        SectionTitle(stringResource(R.string.section_proxy))
        GlassCard(Modifier.fillMaxWidth(), padding = 0.dp) {
            SwitchRow(stringResource(R.string.local_proxy), stringResource(R.string.local_proxy_hint, s.localProxyPort), s.localProxy) { on -> update { it.copy(localProxy = on) } }
            RowDivider()
            val portError = stringResource(R.string.invalid_port)
            EditRow(stringResource(R.string.local_proxy_port), s.localProxyPort.toString(), number = true, validate = { Validation.port(it, portError) }) { text ->
                update { it.copy(localProxyPort = text.toInt()) }
            }
            RowDivider()
            SwitchRow(stringResource(R.string.allow_lan), stringResource(R.string.allow_lan_hint), s.allowLan, enabled = s.localProxy) { on -> update { it.copy(allowLan = on) } }
        }

        SectionTitle(stringResource(R.string.section_testing))
        GlassCard(Modifier.fillMaxWidth(), padding = 0.dp) {
            val urlError = stringResource(R.string.invalid_url)
            EditRow(stringResource(R.string.test_url), s.testUrl, validate = { Validation.testUrl(it, urlError) }) { text -> update { it.copy(testUrl = text) } }
            RowDivider()
            val timeoutError = stringResource(R.string.invalid_timeout)
            EditRow(stringResource(R.string.test_timeout), s.delayTimeoutMs.toString(), stringResource(R.string.ms, s.delayTimeoutMs), number = true,
                validate = { Validation.timeout(it, timeoutError) }) { text -> update { it.copy(delayTimeoutMs = text.toInt()) } }
        }

        SectionTitle(stringResource(R.string.section_geo))
        GlassCard(Modifier.fillMaxWidth(), padding = 0.dp) {
            GeoRow(stringResource(R.string.geoip), geo.geoip, "geo:MMDB" in busy) { model.updateGeo("MMDB") }
            RowDivider()
            GeoRow(stringResource(R.string.geosite), geo.geosite, "geo:GEOSITE" in busy) { model.updateGeo("GEOSITE") }
        }

        SectionTitle(stringResource(R.string.section_app))
        GlassCard(Modifier.fillMaxWidth(), padding = 0.dp) {
            SwitchRow(stringResource(R.string.auto_update_subscriptions), null, s.autoUpdateSubscriptions) { on -> update { it.copy(autoUpdateSubscriptions = on) } }
            RowDivider()
            ChoiceRow(stringResource(R.string.language), Language.entries, language, { it.label(context) }) { choice ->
                language = choice
                onLanguage(choice)
            }
            RowDivider()
            ChoiceRow(stringResource(R.string.log_level), Settings.LOG_LEVELS, s.logLevel, { it }) { level -> update { it.copy(logLevel = level) } }
        }

        SectionTitle(stringResource(R.string.section_about))
        GlassCard(Modifier.fillMaxWidth(), padding = 0.dp) {
            val links = LocalUriHandler.current
            SettingRow("KankiBox ${BuildConfig.VERSION_NAME}", stringResource(R.string.about_core, CONCORD_VERSION))
            RowDivider()
            SettingRow(stringResource(R.string.source_code), SOURCE_URL, onClick = { links.openUri(SOURCE_URL) })
            RowDivider()
            SettingRow(stringResource(R.string.license), stringResource(R.string.license_body))
        }
    }
}

const val CONCORD_VERSION = "v0.1.0+3"
const val SOURCE_URL = "https://github.com/kankiturk8770/kankibox"

fun perAppLabel(mode: PerAppMode): Int = when (mode) {
    PerAppMode.OFF -> R.string.per_app_off
    PerAppMode.ONLY_SELECTED -> R.string.per_app_only
    PerAppMode.BYPASS_SELECTED -> R.string.per_app_bypass
}

@Composable
private fun GeoRow(title: String, present: Boolean, updating: Boolean, onUpdate: () -> Unit) {
    SettingRow(title, stringResource(if (present) R.string.geo_present else R.string.geo_missing)) {
        if (updating) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) else TextButton(onUpdate) { Text(stringResource(R.string.update)) }
    }
}

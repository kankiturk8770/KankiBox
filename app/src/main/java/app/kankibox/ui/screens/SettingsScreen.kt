package app.kankibox.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.model.DnsMode
import app.kankibox.model.Language
import app.kankibox.model.PerAppMode
import app.kankibox.model.RoutingMode
import app.kankibox.model.Settings
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.Page
import app.kankibox.ui.UiChoices
import app.kankibox.ui.components.ChoiceRow
import app.kankibox.ui.components.EditRow
import app.kankibox.ui.components.PageScaffold
import app.kankibox.ui.components.ExpandableSection
import app.kankibox.ui.components.SettingRow
import app.kankibox.ui.components.SwitchRow
import app.kankibox.ui.components.ltr
import app.kankibox.ui.label
import app.kankibox.ui.theme.ThemeMode

@Composable
fun SettingsScreen(model: MainViewModel, ui: UiChoices, open: (Page) -> Unit, onBack: () -> Unit) {
    val app by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    val s = app.settings
    val update = model::updateSettings
    val context = LocalContext.current
    val geo = remember(busy) { model.geoFiles() }

    PageScaffold(stringResource(R.string.settings), onBack) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp),
        ) {
            ExpandableSection(stringResource(R.string.section_routing)) {
                ChoiceRow(stringResource(R.string.routing_mode), RoutingMode.entries, s.routing, { stringResource(it.label) }) { mode -> update { it.copy(routing = mode) } }
                SwitchRow(stringResource(R.string.iran_direct), stringResource(R.string.iran_direct_hint), s.iranDirect) { on ->
                    update { it.copy(iranDirect = on) }
                }
                SwitchRow(
                    stringResource(R.string.block_ads),
                    stringResource(if (geo.geosite) R.string.block_ads_hint else R.string.needs_geosite),
                    s.blockAds,
                    enabled = geo.geosite || s.blockAds,
                ) { on -> update { it.copy(blockAds = on) } }
                SettingRow(stringResource(R.string.custom_rules), pluralStringResource(R.plurals.custom_rules_count, s.customRules.size, s.customRules.size), onClick = { open(Page.RULES) })
                SettingRow(stringResource(R.string.per_app), stringResource(perAppLabel(s.perAppMode)), onClick = { open(Page.PER_APP) })
            }
            ExpandableSection(stringResource(R.string.section_dns)) {
                ChoiceRow(stringResource(R.string.dns_mode), DnsMode.entries, s.dnsMode, { stringResource(if (it == DnsMode.FAKE_IP) R.string.dns_fake_ip else R.string.dns_real_ip) }) { mode ->
                    update { it.copy(dnsMode = mode) }
                }
                val dnsError = stringResource(R.string.invalid_dns)
                EditRow(stringResource(R.string.remote_dns), s.remoteDns.joinToString("\n"), ltr(s.remoteDns.joinToString(", ")), multiline = true, validate = { Validation.dns(it, dnsError) }) { text ->
                    update { it.copy(remoteDns = Validation.dnsList(text)) }
                }
                EditRow(stringResource(R.string.direct_dns), s.directDns.joinToString("\n"), ltr(s.directDns.joinToString(", ")), multiline = true, validate = { Validation.dns(it, dnsError) }) { text ->
                    update { it.copy(directDns = Validation.dnsList(text)) }
                }
            }
            ExpandableSection(stringResource(R.string.section_connection)) {
                SwitchRow(stringResource(R.string.ipv6), stringResource(R.string.ipv6_hint), s.ipv6) { on -> update { it.copy(ipv6 = on) } }
                SwitchRow(stringResource(R.string.sniffing), stringResource(R.string.sniffing_hint), s.sniffing) { on -> update { it.copy(sniffing = on) } }
                val mtuError = stringResource(R.string.invalid_mtu, Settings.MIN_MTU, Settings.MAX_MTU)
                EditRow(stringResource(R.string.mtu), s.mtu.toString(), number = true, validate = { Validation.mtu(it, mtuError) }) { text ->
                    update { it.copy(mtu = text.toInt()) }
                }
            }
            ExpandableSection(stringResource(R.string.section_proxy)) {
                SwitchRow(stringResource(R.string.local_proxy), stringResource(R.string.local_proxy_hint, s.localProxyPort), s.localProxy) { on -> update { it.copy(localProxy = on) } }
                val portError = stringResource(R.string.invalid_port)
                EditRow(stringResource(R.string.local_proxy_port), s.localProxyPort.toString(), number = true, validate = { Validation.port(it, portError) }) { text ->
                    update { it.copy(localProxyPort = text.toInt()) }
                }
                SwitchRow(stringResource(R.string.allow_lan), stringResource(R.string.allow_lan_hint), s.allowLan, enabled = s.localProxy) { on -> update { it.copy(allowLan = on) } }
            }
            ExpandableSection(stringResource(R.string.section_testing)) {
                val urlError = stringResource(R.string.invalid_url)
                EditRow(stringResource(R.string.test_url), s.testUrl, ltr(s.testUrl), validate = { Validation.testUrl(it, urlError) }) { text -> update { it.copy(testUrl = text) } }
                val timeoutError = stringResource(R.string.invalid_timeout)
                EditRow(
                    stringResource(R.string.test_timeout), s.delayTimeoutMs.toString(), stringResource(R.string.ms, s.delayTimeoutMs), number = true,
                    validate = { Validation.timeout(it, timeoutError) },
                ) { text -> update { it.copy(delayTimeoutMs = text.toInt()) } }
            }
            ExpandableSection(stringResource(R.string.section_geo)) {
                GeoRow(stringResource(R.string.geoip), geo.geoip, "geo:MMDB" in busy) { model.updateGeo("MMDB") }
                GeoRow(stringResource(R.string.geosite), geo.geosite, "geo:GEOSITE" in busy) { model.updateGeo("GEOSITE") }
                GeoSources(model, s.core)
            }
            CoreSettings(model, s.core)
            ExpandableSection(stringResource(R.string.section_app)) {
                SwitchRow(stringResource(R.string.auto_update_subscriptions), null, s.autoUpdateSubscriptions) { on -> update { it.copy(autoUpdateSubscriptions = on) } }
                ChoiceRow(stringResource(R.string.theme), ThemeMode.entries, ui.theme, { stringResource(it.label) }, ui.onTheme)
                ChoiceRow(stringResource(R.string.language), Language.entries, ui.language, { it.label(context) }, ui.onLanguage)
                ChoiceRow(stringResource(R.string.log_level), Settings.LOG_LEVELS, s.logLevel, { it }) { level -> update { it.copy(logLevel = level) } }
            }
        }
    }
}

val RoutingMode.label: Int
    get() = when (this) {
        RoutingMode.RULE -> R.string.routing_rule
        RoutingMode.GLOBAL -> R.string.routing_global
        RoutingMode.DIRECT -> R.string.routing_direct
    }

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

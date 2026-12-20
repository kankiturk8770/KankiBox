package app.kankibox.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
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
import app.kankibox.ui.label
import app.kankibox.ui.theme.Kanki

/** What most people change, then everything technical folded under Advanced. */
@Composable
fun SettingsScreen(model: MainViewModel, open: (Page) -> Unit, onLanguage: (Language) -> Unit) {
    val app by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    val s = app.settings
    val update = model::updateSettings
    val context = LocalContext.current
    var language by remember { mutableStateOf(LanguagePrefs.load(context)) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    val geo = remember(busy) { model.geoFiles() }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 120.dp)) {
        Text(stringResource(R.string.tab_settings), Modifier.padding(start = 4.dp, top = 12.dp, bottom = 8.dp), style = MaterialTheme.typography.headlineMedium)

        SectionTitle(stringResource(R.string.section_connection))
        GlassCard(Modifier.fillMaxWidth(), padding = 0.dp) {
            ChoiceRow(stringResource(R.string.routing_mode), RoutingMode.entries, s.routing, { stringResource(it.label) }) { mode -> update { it.copy(routing = mode) } }
            RowDivider()
            SwitchRow(stringResource(R.string.iran_direct), stringResource(R.string.iran_direct_hint), s.iranDirect) { on -> update { it.copy(iranDirect = on) } }
            RowDivider()
            val fetching = "geo:${MainViewModel.GEOSITE}" in busy
            SettingRow(stringResource(R.string.block_ads), onClick = if (fetching) null else ({ model.setBlockAds(!s.blockAds) })) {
                if (fetching) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) else Switch(s.blockAds, model::setBlockAds)
            }
            RowDivider()
            SettingRow(stringResource(R.string.per_app), stringResource(perAppLabel(s.perAppMode)), onClick = { open(Page.PER_APP) })
        }

        SectionTitle(stringResource(R.string.section_app))
        GlassCard(Modifier.fillMaxWidth(), padding = 0.dp) {
            SettingRow(
                stringResource(R.string.subscriptions),
                pluralStringResource(R.plurals.subscriptions_count, app.subscriptions.size, app.subscriptions.size),
                onClick = { open(Page.SUBSCRIPTIONS) },
            )
            RowDivider()
            SwitchRow(stringResource(R.string.auto_update_subscriptions), null, s.autoUpdateSubscriptions) { on -> update { it.copy(autoUpdateSubscriptions = on) } }
            RowDivider()
            ChoiceRow(stringResource(R.string.language), Language.entries, language, { it.label(context) }) { choice ->
                language = choice
                onLanguage(choice)
            }
        }

        Spacer(Modifier.height(12.dp))
        GlassCard(Modifier.fillMaxWidth(), padding = 0.dp) {
            val turn by animateFloatAsState(if (advanced) 180f else 0f, label = "advanced")
            SettingRow(stringResource(R.string.advanced), onClick = { advanced = !advanced }) {
                Icon(Icons.Rounded.ExpandMore, null, Modifier.rotate(turn), tint = Kanki.TextDim)
            }
        }
        AnimatedVisibility(advanced, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column { Advanced(model, s, geo.geoip, geo.geosite, busy, open) }
        }

        SectionTitle(stringResource(R.string.section_about))
        GlassCard(Modifier.fillMaxWidth(), padding = 0.dp) {
            val links = LocalUriHandler.current
            SettingRow("KankiBox ${BuildConfig.VERSION_NAME}", stringResource(R.string.about_summary), onClick = { links.openUri(SOURCE_URL) })
        }
    }
}

@Composable
private fun Advanced(model: MainViewModel, s: Settings, geoip: Boolean, geosite: Boolean, busy: Set<String>, open: (Page) -> Unit) {
    val update = model::updateSettings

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

    SectionTitle(stringResource(R.string.section_network))
    GlassCard(Modifier.fillMaxWidth(), padding = 0.dp) {
        SwitchRow(stringResource(R.string.ipv6), null, s.ipv6) { on -> update { it.copy(ipv6 = on) } }
        RowDivider()
        SwitchRow(stringResource(R.string.sniffing), null, s.sniffing) { on -> update { it.copy(sniffing = on) } }
        RowDivider()
        val mtuError = stringResource(R.string.invalid_mtu, Settings.MIN_MTU, Settings.MAX_MTU)
        EditRow(stringResource(R.string.mtu), s.mtu.toString(), number = true, validate = { Validation.mtu(it, mtuError) }) { text ->
            update { it.copy(mtu = text.toInt()) }
        }
        RowDivider()
        SettingRow(stringResource(R.string.custom_rules), pluralStringResource(R.plurals.custom_rules_count, s.customRules.size, s.customRules.size), onClick = { open(Page.RULES) })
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
        GeoRow(stringResource(R.string.geoip), geoip, "geo:${MainViewModel.GEOIP}" in busy) { model.updateGeo(MainViewModel.GEOIP) }
        RowDivider()
        GeoRow(stringResource(R.string.geosite), geosite, "geo:${MainViewModel.GEOSITE}" in busy) { model.updateGeo(MainViewModel.GEOSITE) }
    }

    SectionTitle(stringResource(R.string.section_logs))
    GlassCard(Modifier.fillMaxWidth(), padding = 0.dp) {
        ChoiceRow(stringResource(R.string.log_level), Settings.LOG_LEVELS, s.logLevel, { it }) { level -> update { it.copy(logLevel = level) } }
        RowDivider()
        SettingRow(stringResource(R.string.logs), onClick = { open(Page.LOGS) })
    }
}

const val SOURCE_URL = "https://github.com/kankiturk8770/kankibox"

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

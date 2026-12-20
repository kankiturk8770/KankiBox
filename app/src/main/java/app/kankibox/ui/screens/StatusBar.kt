package app.kankibox.ui.screens

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.app.Delay
import app.kankibox.core.Traffic
import app.kankibox.ui.ExitCheck
import app.kankibox.ui.components.PingBadge
import app.kankibox.ui.components.ltr
import app.kankibox.ui.theme.Mono
import app.kankibox.ui.theme.kanki
import app.kankibox.util.countryName
import app.kankibox.util.formatDuration
import app.kankibox.util.formatSpeed
import app.kankibox.vpn.VpnState
import kotlinx.coroutines.delay

private val POWER = 56.dp
private val HALO = 8.dp
private val MAX_WIDTH = 520.dp
private const val TICK_MS = 1000L

/** What the dock shows: the connection, the server traffic goes to, its delay, speeds and exit. */
data class StatusInfo(
    val vpn: VpnState,
    val serverName: String?,
    /** While connected the live delay of the connection, otherwise the selected server's last test. */
    val delay: Delay?,
    val traffic: Traffic?,
    val exit: ExitCheck?,
    val probing: Boolean,
)

/**
 * The dock over the bottom of the server list. Its text says the state, the server traffic goes
 * to and, while connected, the exit address with its country and the speeds; the round badge is
 * the delay; the power button connects (red while off, green with a dark glyph while on). Tapping
 * the dock tests the connection, or the selected server while disconnected. The button stays on
 * the physical right in both directions, under the thumb; the text keeps the language's direction.
 */
@Composable
fun StatusBar(info: StatusInfo, onTest: () -> Unit, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val textDirection = LocalLayoutDirection.current
    val shape = RoundedCornerShape(36.dp)
    Box(
        modifier
            .widthIn(max = MAX_WIDTH)
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp),
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .shadow(4.dp, shape)
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(enabled = !info.vpn.busy, onClick = onTest)
                    .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides textDirection) {
                    Readout(info, Modifier.weight(1f))
                }
                Spacer(Modifier.width(8.dp))
                if (info.delay != null || info.vpn is VpnState.Connected) {
                    PingBadge(info.delay, size = 40.dp, onClick = if (info.vpn.busy) null else onTest)
                    Spacer(Modifier.width(6.dp))
                }
                PowerButton(info.vpn, onToggle)
            }
        }
    }
}

/** Up to three short lines: state (with uptime), server, then exit and country, a test or speeds. */
@Composable
private fun Readout(info: StatusInfo, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val server = info.serverName ?: stringResource(R.string.no_server_selected)
    val vpn = info.vpn
    val head = when (vpn) {
        VpnState.Idle -> stringResource(R.string.status_idle)
        VpnState.Connecting -> stringResource(R.string.state_connecting)
        VpnState.Disconnecting -> stringResource(R.string.state_disconnecting)
        is VpnState.Failed -> stringResource(R.string.state_failed)
        is VpnState.Connected -> stringResource(R.string.status_connected, uptime(vpn.since))
    }
    val headColor = when (vpn) {
        is VpnState.Connected -> MaterialTheme.kanki.delayGood
        is VpnState.Failed -> scheme.error
        else -> scheme.onSurfaceVariant
    }
    Column(modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(head, style = MaterialTheme.typography.labelMedium, color = headColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(server, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        when {
            vpn is VpnState.Failed -> Text(vpn.message, style = MaterialTheme.typography.bodySmall, color = scheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis)
            vpn !is VpnState.Connected -> Unit
            info.probing -> Detail(stringResource(R.string.status_testing))
            info.exit != null -> ExitLine(info.exit)
            info.traffic != null -> Detail("↑ ${formatSpeed(info.traffic.up)}   ↓ ${formatSpeed(info.traffic.down)}", mono = true)
            else -> Detail(stringResource(R.string.status_tap_to_test))
        }
    }
}

@Composable
private fun Detail(text: String, mono: Boolean = false) {
    Text(
        text,
        style = if (mono) MaterialTheme.typography.bodySmall.merge(Mono) else MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The exit address and a badge with the country's flag and name. */
@Composable
private fun ExitLine(check: ExitCheck) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            ltr(check.exit.ip),
            Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.bodySmall.merge(Mono),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val country = check.exit.country
        if (country.isNotEmpty()) Pill(listOf(flag(country), countryName(country)).filter(String::isNotEmpty).joinToString(" "), accent = true)
    }
}

/** Red while off, amber while busy, green with a halo and a dark glyph while connected. */
@Composable
private fun PowerButton(vpn: VpnState, onClick: () -> Unit) {
    val colors = MaterialTheme.kanki
    val on = vpn is VpnState.Connected
    val fill = when {
        vpn.busy -> colors.connectBusy
        on -> colors.connectOn
        else -> colors.connectOff
    }
    val glyph = if (on || vpn.busy) colors.onConnectOn else colors.onConnectOff
    val label = stringResource(if (on) R.string.action_disconnect else R.string.action_connect)
    Box(Modifier.size(POWER + HALO), contentAlignment = Alignment.Center) {
        if (on) Box(Modifier.size(POWER + HALO).clip(CircleShape).background(fill.copy(alpha = HALO_ALPHA)))
        Box(
            Modifier
                .size(POWER)
                .shadow(if (on) 10.dp else 3.dp, CircleShape, ambientColor = fill, spotColor = fill)
                .clip(CircleShape)
                .background(fill)
                .clickable(enabled = !vpn.busy, role = Role.Button, onClickLabel = label, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            if (vpn.busy) {
                CircularProgressIndicator(Modifier.size(26.dp), color = glyph, strokeWidth = 2.5.dp)
            } else {
                Icon(Icons.Rounded.PowerSettingsNew, null, Modifier.size(30.dp), tint = glyph)
            }
        }
    }
}

private const val HALO_ALPHA = 0.28f

/** Time since [since] (elapsed-realtime millis), ticking every second while shown. */
@Composable
private fun uptime(since: Long): String {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(since) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(TICK_MS)
        }
    }
    return formatDuration(now - since)
}

/** The flag emoji of a two-letter country code. */
fun flag(country: String): String {
    if (country.length != 2 || !country.all { it in 'A'..'Z' }) return ""
    return country.map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }.joinToString("")
}

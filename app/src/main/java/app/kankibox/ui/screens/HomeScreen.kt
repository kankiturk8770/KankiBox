package app.kankibox.ui.screens

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.model.RoutingMode
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.components.DelayBadge
import app.kankibox.ui.components.GlassCard
import app.kankibox.ui.components.NodeBadges
import app.kankibox.ui.components.tabBarClearance
import app.kankibox.ui.theme.Kanki
import app.kankibox.ui.theme.Mono
import app.kankibox.util.formatBytes
import app.kankibox.util.formatDuration
import app.kankibox.util.formatSpeed
import app.kankibox.vpn.VpnState
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(model: MainViewModel, onConnect: () -> Unit, onServers: () -> Unit) {
    val app by model.state.collectAsState()
    val vpn by model.vpn.collectAsState()
    val traffic by model.traffic.collectAsState()
    val delays by model.delays.collectAsState()
    val exit by model.exit.collectAsState()
    val busy by model.busy.collectAsState()
    val settings = app.settings
    val node = app.nodes.firstOrNull { it.id == settings.selectedNodeId }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = tabBarClearance()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("KankiBox", style = MaterialTheme.typography.headlineMedium, color = Kanki.Text)
            Spacer(Modifier.weight(1f))
            Text(statusText(vpn), style = MaterialTheme.typography.labelLarge, color = statusColor(vpn))
        }
        Spacer(Modifier.height(36.dp))
        ConnectButton(vpn) {
            when (vpn) {
                is VpnState.Connected -> model.disconnect()
                VpnState.Idle, is VpnState.Failed -> onConnect()
                VpnState.Connecting, VpnState.Disconnecting -> Unit
            }
        }
        Spacer(Modifier.height(16.dp))
        Uptime(vpn)
        (vpn as? VpnState.Failed)?.let {
            Text(it.message, Modifier.padding(top = 8.dp), color = Kanki.Red, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(28.dp))

        GlassCard(Modifier.fillMaxWidth(), onClick = onServers) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.home_server), style = MaterialTheme.typography.labelSmall, color = Kanki.TextFaint)
                    Text(
                        if (settings.autoSelect && app.nodes.size > 1) stringResource(R.string.auto_select) else node?.name ?: stringResource(R.string.home_no_server),
                        style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (node != null && !settings.autoSelect) {
                        Spacer(Modifier.height(8.dp))
                        NodeBadges(node)
                    }
                }
                if (node != null) DelayBadge(delays[node.id])
                Icon(Icons.Rounded.ChevronRight, null, tint = Kanki.TextFaint)
            }
            if (app.nodes.size > 1) {
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.auto_select_hint), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = Kanki.TextDim)
                    Switch(settings.autoSelect, model::setAutoSelect)
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Stat(Modifier.weight(1f), Icons.Rounded.ArrowUpward, Kanki.Violet, stringResource(R.string.upload), traffic?.let { formatSpeed(it.up) } ?: "—", traffic?.let { formatBytes(it.totalUp) })
            Stat(Modifier.weight(1f), Icons.Rounded.ArrowDownward, Kanki.Cyan, stringResource(R.string.download), traffic?.let { formatSpeed(it.down) } ?: "—", traffic?.let { formatBytes(it.totalDown) })
        }
        Spacer(Modifier.height(12.dp))

        GlassCard(Modifier.fillMaxWidth(), onClick = if (vpn is VpnState.Connected) model::probeExit else null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Public, null, tint = Kanki.Green)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.exit_ip), style = MaterialTheme.typography.labelSmall, color = Kanki.TextFaint)
                    Text(
                        exit?.let { "${it.ip}  ${flag(it.country)} ${it.country}" }
                            ?: stringResource(if (vpn is VpnState.Connected) R.string.exit_tap else R.string.exit_offline),
                        style = MaterialTheme.typography.bodyLarge.merge(Mono),
                    )
                }
                if ("exit" in busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
        Spacer(Modifier.height(12.dp))

        GlassCard(Modifier.fillMaxWidth(), padding = 6.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RoutingMode.entries.forEach { mode ->
                    val active = settings.routing == mode
                    Text(
                        stringResource(mode.label),
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (active) Kanki.GlassStrong else Color.Transparent)
                            .clickable { model.updateSettings { it.copy(routing = mode) } }
                            .padding(vertical = 10.dp),
                        color = if (active) Kanki.Cyan else Kanki.TextDim,
                        style = MaterialTheme.typography.labelLarge,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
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

@Composable
private fun statusText(vpn: VpnState): String = stringResource(
    when (vpn) {
        VpnState.Idle -> R.string.state_idle
        VpnState.Connecting -> R.string.state_connecting
        is VpnState.Connected -> R.string.state_connected
        VpnState.Disconnecting -> R.string.state_disconnecting
        is VpnState.Failed -> R.string.state_failed
    },
)

private fun statusColor(vpn: VpnState): Color = when (vpn) {
    is VpnState.Connected -> Kanki.Green
    is VpnState.Failed -> Kanki.Red
    VpnState.Idle -> Kanki.TextDim
    else -> Kanki.Amber
}

/** The big power button: a glowing ring that spins while connecting and turns green when up. */
@Composable
private fun ConnectButton(vpn: VpnState, onClick: () -> Unit) {
    val connected = vpn is VpnState.Connected
    val busy = vpn.busy
    val spin = rememberInfiniteTransition(label = "spin")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "angle")
    val pulse by spin.animateFloat(0.35f, 0.7f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "pulse")
    val tint by animateColorAsState(if (connected) Kanki.Green else if (busy) Kanki.Amber else Kanki.TextDim, label = "tint")
    Box(Modifier.size(208.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val glow = if (connected) Kanki.Green else Kanki.Violet
            drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = if (connected || busy) pulse * 0.45f else 0.12f), Color.Transparent)), radius = size.minDimension / 2)
            val stroke = 5.dp.toPx()
            val inset = stroke * 3
            val ring = androidx.compose.ui.geometry.Size(size.width - inset * 2, size.height - inset * 2)
            drawArc(
                brush = if (connected) Kanki.Live else Kanki.Accent,
                startAngle = if (busy) angle else -90f,
                sweepAngle = if (busy) 110f else 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = ring,
                style = Stroke(stroke, cap = StrokeCap.Round),
                alpha = if (connected || busy) 1f else 0.45f,
            )
        }
        Box(
            Modifier
                .size(150.dp)
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(Kanki.GlassStrong, Kanki.Black)))
                .border(1.dp, Kanki.Edge, CircleShape)
                .clickable(enabled = !busy, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.PowerSettingsNew, stringResource(if (connected) R.string.action_disconnect else R.string.action_connect), Modifier.size(64.dp), tint = tint)
        }
    }
}

@Composable
private fun Uptime(vpn: VpnState) {
    val since = (vpn as? VpnState.Connected)?.since ?: return
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(since) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    Text(formatDuration(now - since), style = MaterialTheme.typography.titleLarge.merge(Mono), color = Kanki.Text)
}

@Composable
private fun Stat(modifier: Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color, label: String, value: String, total: String?) {
    GlassCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(16.dp), tint = color)
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = Kanki.TextFaint)
        }
        Spacer(Modifier.height(6.dp))
        Text(value, style = MaterialTheme.typography.titleMedium.merge(Mono))
        if (total != null) Text(total, style = MaterialTheme.typography.bodySmall.merge(Mono), color = Kanki.TextDim)
    }
}

/** The flag emoji of a two-letter country code. */
fun flag(country: String): String {
    if (country.length != 2 || !country.all { it in 'A'..'Z' }) return ""
    return country.map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }.joinToString("")
}

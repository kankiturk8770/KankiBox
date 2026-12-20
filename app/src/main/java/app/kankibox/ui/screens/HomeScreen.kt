package app.kankibox.ui.screens

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.app.Delay
import app.kankibox.core.ServiceCheck
import app.kankibox.core.Traffic
import app.kankibox.store.choice
import app.kankibox.ui.ConnectionCheck
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.Page
import app.kankibox.ui.components.DelayBadge
import app.kankibox.ui.components.GlassCard
import app.kankibox.ui.components.NodeBadges
import app.kankibox.ui.components.RowDivider
import app.kankibox.ui.theme.Kanki
import app.kankibox.ui.theme.Mono
import app.kankibox.util.countryName
import app.kankibox.util.formatBytes
import app.kankibox.util.formatDuration
import app.kankibox.util.formatSpeed
import app.kankibox.vpn.VpnState
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(model: MainViewModel, onConnect: () -> Unit, open: (Page) -> Unit, onServers: () -> Unit) {
    val app by model.state.collectAsState()
    val vpn by model.vpn.collectAsState()
    val traffic by model.traffic.collectAsState()
    val delays by model.delays.collectAsState()
    val check by model.check.collectAsState()
    val services by model.services.collectAsState()
    val settings = app.settings
    val choice = app.choice()
    val auto = choice.auto
    val node = choice.node
    val profile = choice.profile
    val connected = vpn is VpnState.Connected

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 110.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.app_name), Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, color = Kanki.Text)
            StatusPill(vpn)
        }
        Spacer(Modifier.height(32.dp))
        ConnectButton(vpn) {
            when (vpn) {
                is VpnState.Connected -> model.disconnect()
                VpnState.Idle, is VpnState.Failed -> onConnect()
                VpnState.Connecting, VpnState.Disconnecting -> Unit
            }
        }
        Spacer(Modifier.height(14.dp))
        Uptime(vpn)
        (vpn as? VpnState.Failed)?.let {
            Text(it.message, Modifier.padding(top = 4.dp), color = Kanki.Red, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(24.dp))

        // With a Clash profile running, the card opens its groups: that is where its route is chosen.
        GlassCard(Modifier.fillMaxWidth(), padding = 0.dp, onClick = if (profile != null) ({ open(Page.Groups(profile.id)) }) else onServers) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            auto -> stringResource(R.string.auto_select)
                            node != null -> node.name
                            choice.target != null -> choice.target
                            else -> stringResource(R.string.home_no_server)
                        },
                        style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (auto || node != null || choice.target != null) Kanki.Text else Kanki.TextDim,
                    )
                    profile?.let {
                        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.AccountTree, null, Modifier.size(14.dp), tint = Kanki.Violet)
                            Spacer(Modifier.width(6.dp))
                            Text(it.name, style = MaterialTheme.typography.bodySmall, color = Kanki.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (node != null && !auto) {
                        Spacer(Modifier.height(8.dp))
                        NodeBadges(node)
                    }
                }
                if (node != null && !auto) DelayBadge(delays[node.id])
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Kanki.TextFaint)
            }
            // A profile has its own automatic groups; KankiBox's own auto pick is for its own servers.
            if (app.nodes.size > 1 && profile == null) {
                RowDivider()
                Row(
                    Modifier.fillMaxWidth().clickable { model.setAutoSelect(!settings.autoSelect) }.padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.auto_select_hint), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Kanki.TextDim)
                    Switch(settings.autoSelect, model::setAutoSelect)
                }
            }
        }

        AnimatedVisibility(connected, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column {
                Spacer(Modifier.height(12.dp))
                ConnectionCard(check, model::checkConnection)
                Spacer(Modifier.height(12.dp))
                ServicesCard(services) { open(Page.Services) }
                Spacer(Modifier.height(12.dp))
                TrafficRow(traffic)
            }
        }
    }
}

/** A dot and a word: where the connection is. */
@Composable
private fun StatusPill(vpn: VpnState) {
    val color by animateColorAsState(statusColor(vpn), label = "status")
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Text(statusText(vpn), style = MaterialTheme.typography.labelLarge, color = color)
    }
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
    VpnState.Connecting, VpnState.Disconnecting -> Kanki.Amber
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
            drawArc(
                brush = if (connected) Kanki.Live else Kanki.Accent,
                startAngle = if (busy) angle else -90f,
                sweepAngle = if (busy) 110f else 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(size.width - inset * 2, size.height - inset * 2),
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

/** v2rayNG's "tap to check": the delay through the running connection, and where it comes out. */
@Composable
private fun ConnectionCard(check: ConnectionCheck?, onCheck: () -> Unit) {
    val running = check == ConnectionCheck.Running
    GlassCard(Modifier.fillMaxWidth(), onClick = if (running) null else onCheck) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Public, null, tint = if (check is ConnectionCheck.Failed) Kanki.Red else Kanki.Green)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                when (check) {
                    null -> Text(stringResource(R.string.check_tap), style = MaterialTheme.typography.bodyLarge)
                    ConnectionCheck.Running -> Text(stringResource(R.string.check_running), style = MaterialTheme.typography.bodyLarge, color = Kanki.TextDim)
                    is ConnectionCheck.Failed -> Text(
                        stringResource(if (check.timeout) R.string.check_timeout else R.string.check_failed),
                        style = MaterialTheme.typography.bodyLarge, color = Kanki.Red,
                    )
                    is ConnectionCheck.Passed -> {
                        val exit = check.exit
                        if (exit == null) {
                            Text(stringResource(R.string.check_passed), style = MaterialTheme.typography.bodyLarge)
                        } else {
                            Text("${flag(exit.country)} ${countryName(exit.country)}".trim(), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(exit.ip, style = MaterialTheme.typography.bodySmall.merge(Mono), color = Kanki.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            when (check) {
                ConnectionCheck.Running -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                is ConnectionCheck.Passed -> DelayBadge(Delay.Ms(check.delayMs))
                else -> Icon(Icons.Rounded.Refresh, stringResource(R.string.check_tap), tint = Kanki.TextFaint)
            }
        }
    }
}

/** The way to the service check: after one ran, how many services work. */
@Composable
private fun ServicesCard(services: Map<String, ServiceCheck>, onOpen: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth(), onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Apps, null, tint = Kanki.Cyan)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.services), style = MaterialTheme.typography.bodyLarge)
                val working = services.values.count { ServiceState.of(it.status) == ServiceState.WORKS }
                Text(
                    if (services.isEmpty()) stringResource(R.string.services_hint) else stringResource(R.string.services_summary, working, services.size),
                    style = MaterialTheme.typography.bodySmall, color = Kanki.TextDim,
                )
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Kanki.TextFaint)
        }
    }
}

@Composable
private fun TrafficRow(traffic: Traffic?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Stat(Modifier.weight(1f), Icons.Rounded.ArrowUpward, Kanki.Violet, stringResource(R.string.upload), traffic?.up, traffic?.totalUp)
        Stat(Modifier.weight(1f), Icons.Rounded.ArrowDownward, Kanki.Cyan, stringResource(R.string.download), traffic?.down, traffic?.totalDown)
    }
}

@Composable
private fun Stat(modifier: Modifier, icon: ImageVector, color: Color, label: String, speed: Long?, total: Long?) {
    GlassCard(modifier, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, label, Modifier.size(18.dp), tint = color)
            Spacer(Modifier.width(8.dp))
            Column {
                Text(speed?.let(::formatSpeed) ?: "—", style = MaterialTheme.typography.titleSmall.merge(Mono), maxLines = 1)
                Text(total?.let(::formatBytes) ?: "—", style = MaterialTheme.typography.bodySmall.merge(Mono), color = Kanki.TextDim, maxLines = 1)
            }
        }
    }
}

/** The flag emoji of a two-letter country code. */
fun flag(country: String): String {
    if (country.length != 2 || !country.all { it in 'A'..'Z' }) return ""
    return country.map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }.joinToString("")
}

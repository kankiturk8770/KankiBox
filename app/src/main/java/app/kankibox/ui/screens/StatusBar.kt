package app.kankibox.ui.screens

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kankibox.R
import app.kankibox.app.Delay
import app.kankibox.core.Traffic
import app.kankibox.ui.ExitCheck
import app.kankibox.ui.theme.kanki
import app.kankibox.util.formatDuration
import app.kankibox.util.formatSpeed
import app.kankibox.vpn.VpnState
import kotlinx.coroutines.delay

private val BUTTON = 56.dp
private val MAX_WIDTH = 480.dp
private const val TEXT_SP = 14f
private const val TEXT_MIN_SP = 10f
private const val LINE_HEIGHT = 1.3f
private const val TICK_MS = 1000L

/** What the bar says, from the connection and the last test. */
data class StatusInfo(
    val vpn: VpnState,
    val serverName: String?,
    val delay: Delay?,
    val traffic: Traffic?,
    val exit: ExitCheck?,
    val probing: Boolean,
)

/**
 * The bar over the bottom of the server list: the status in a rounded track (tap it to test the
 * connection, or the selected server while disconnected) and the round connect button. The button
 * stays on the physical right in both directions, under the thumb; the text keeps the language's
 * direction and shrinks to stay within two lines.
 */
@Composable
fun StatusBar(info: StatusInfo, onTest: () -> Unit, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val message = statusMessage(info)
    val failed = info.vpn is VpnState.Failed
    val textDirection = LocalLayoutDirection.current
    val twoLines = with(LocalDensity.current) { (TEXT_SP * LINE_HEIGHT * 2).sp.toDp() }
    val trackHeight = maxOf(BUTTON + 4.dp, twoLines + 20.dp)
    val inset = (trackHeight - BUTTON) / 2
    Box(
        modifier
            .widthIn(max = MAX_WIDTH)
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 14.dp),
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(Modifier.fillMaxWidth().height(trackHeight)) {
                Box(
                    Modifier
                        .matchParentSize()
                        .shadow(3.dp, CircleShape)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable(enabled = !info.vpn.busy, onClick = onTest),
                )
                CompositionLocalProvider(LocalLayoutDirection provides textDirection) {
                    Box(
                        Modifier.align(Alignment.CenterStart).fillMaxWidth().absolutePadding(left = 20.dp, right = BUTTON + inset + 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        var size by remember(message) { mutableFloatStateOf(TEXT_SP) }
                        Text(
                            message,
                            Modifier.semantics { contentDescription = message },
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = size.sp,
                                lineHeight = (size * LINE_HEIGHT).sp,
                                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
                            ),
                            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Start,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = { layout -> if (layout.hasVisualOverflow && size > TEXT_MIN_SP) size = (size - 1f).coerceAtLeast(TEXT_MIN_SP) },
                        )
                    }
                }
                ConnectButton(info.vpn, onToggle, Modifier.align(Alignment.CenterEnd).padding(end = inset))
            }
        }
    }
}

@Composable
private fun ConnectButton(vpn: VpnState, onClick: () -> Unit, modifier: Modifier) {
    val on = vpn is VpnState.Connected
    val colors = MaterialTheme.kanki
    FloatingActionButton(
        onClick = { if (!vpn.busy) onClick() },
        modifier = modifier.size(BUTTON),
        shape = CircleShape,
        containerColor = if (on || vpn == VpnState.Connecting) colors.connectOn else colors.connectOff,
        contentColor = Color.White,
        elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 3.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (vpn.busy) {
                CircularProgressIndicator(Modifier.size(28.dp), color = Color.White, strokeWidth = 2.5.dp)
            } else {
                Icon(
                    if (on) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    stringResource(if (on) R.string.action_disconnect else R.string.action_connect),
                    Modifier.size(28.dp),
                )
            }
        }
    }
}

/** Two lines: the state, then the server, its test, the exit address or the speeds. */
@Composable
private fun statusMessage(info: StatusInfo): String {
    val server = info.serverName ?: stringResource(R.string.no_server_selected)
    return when (val vpn = info.vpn) {
        VpnState.Idle -> stringResource(R.string.status_idle) + "\n" + idleDetail(server, info.delay)
        VpnState.Connecting -> stringResource(R.string.state_connecting) + "\n" + server
        VpnState.Disconnecting -> stringResource(R.string.state_disconnecting)
        is VpnState.Failed -> stringResource(R.string.state_failed) + "\n" + vpn.message
        is VpnState.Connected -> {
            val head = stringResource(R.string.status_connected, uptime(vpn.since))
            val exit = info.exit
            val detail = when {
                info.probing -> stringResource(R.string.status_testing)
                exit != null -> stringResource(R.string.status_exit, exit.ms, exit.exit.ip, listOf(flag(exit.exit.country), exit.exit.country).filter(String::isNotEmpty).joinToString(" "))
                info.traffic != null -> "↑ ${formatSpeed(info.traffic.up)}   ↓ ${formatSpeed(info.traffic.down)}"
                else -> stringResource(R.string.status_tap_to_test)
            }
            "$head\n$detail"
        }
    }
}

@Composable
private fun idleDetail(server: String, delay: Delay?): String = when (delay) {
    null -> server
    Delay.Testing -> stringResource(R.string.status_testing_server, server)
    Delay.Timeout -> "$server · ${stringResource(R.string.delay_timeout)}"
    Delay.Failed -> "$server · ${stringResource(R.string.delay_failed)}"
    is Delay.Ms -> "$server · ${stringResource(R.string.ms, delay.value)}"
}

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

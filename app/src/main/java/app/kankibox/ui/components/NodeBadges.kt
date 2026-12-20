package app.kankibox.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.app.Delay
import app.kankibox.model.Node
import app.kankibox.ui.theme.Kanki

/** The protocol as people know it: VLESS, HY2, AWG… */
val Node.protocolLabel: String
    get() = when (type) {
        "ss" -> "SS"
        "ssr" -> "SSR"
        "hysteria2" -> "HY2"
        "hysteria" -> "HY"
        "wireguard" -> if (proxy["amnezia-wg-option"] != null) "AWG" else "WG"
        "socks5" -> "SOCKS"
        "anytls" -> "AnyTLS"
        else -> type.uppercase()
    }

/** The transport when it says something: plain TCP and the QUIC protocols' own UDP say nothing. */
val Node.transportLabel: String?
    get() = when (transport) {
        "tcp", "udp" -> null
        "httpupgrade" -> "HTTPUpgrade"
        "h3-l4proxy" -> "H3-L4"
        else -> transport.uppercase()
    }

/** Protocol, transport, security and UDP (games and calls), each in its own color. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NodeBadges(node: Node, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Badge(node.protocolLabel, Kanki.Cyan)
        node.transportLabel?.let { Badge(it, Kanki.Violet) }
        when (node.security) {
            "reality" -> Badge("REALITY", Kanki.Green)
            "tls" -> Badge("TLS", Kanki.Green)
        }
        if (node.supportsUdp) Badge("UDP", Kanki.TextDim)
    }
}

/** The last delay test, as a colored pill; a small spinner while it runs. */
@Composable
fun DelayBadge(delay: Delay?, modifier: Modifier = Modifier) {
    when (delay) {
        null -> Unit
        Delay.Testing -> CircularProgressIndicator(modifier.padding(horizontal = 6.dp).size(14.dp), color = Kanki.TextDim, strokeWidth = 1.5.dp)
        Delay.Timeout -> Badge(stringResource(R.string.delay_timeout), Kanki.Red, modifier)
        Delay.Failed -> Badge(stringResource(R.string.delay_failed), Kanki.Red, modifier)
        is Delay.Ms -> Badge(stringResource(R.string.delay_ms, delay.value), Kanki.delayColor(delay.value), modifier)
    }
}

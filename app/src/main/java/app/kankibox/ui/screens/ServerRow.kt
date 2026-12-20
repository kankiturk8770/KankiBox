package app.kankibox.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kankibox.R
import app.kankibox.app.Delay
import app.kankibox.model.Node
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.components.PingBadge
import app.kankibox.ui.components.QrImage
import app.kankibox.ui.components.ltr
import app.kankibox.ui.theme.kanki
import app.kankibox.util.formatDateTime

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

/**
 * What a server is, as short badges under its name: protocol, transport, security and UDP, as in
 * `VLESS · WS · TLS · UDP`. Plain TCP is not shown; QUIC-based protocols show QUIC.
 */
val Node.tags: List<String>
    get() = buildList {
        add(protocolLabel)
        when (val via = transport) {
            "tcp" -> Unit
            "udp" -> if (type != "wireguard") add("QUIC")
            else -> add(TRANSPORT_LABELS[via] ?: via.uppercase())
        }
        when (security) {
            "tls" -> add("TLS")
            "reality" -> add("REALITY")
        }
        if (supportsUdp) add("UDP")
    }

private val TRANSPORT_LABELS = mapOf("grpc" to "gRPC", "httpupgrade" to "HTTPUpgrade")

/**
 * The server address with its middle hidden, so a screenshot of the list does not give the server
 * away: `203.*.*.45:443`, `sub***.com:443`.
 */
fun maskedAddress(server: String, port: Int): String {
    val octets = server.split('.')
    val host = when {
        octets.size == 4 && octets.all { part -> part.isNotEmpty() && part.all(Char::isDigit) } -> "${octets[0]}.*.*.${octets[3]}"
        server.length <= MASK_MIN -> server
        else -> server.take(MASK_HEAD) + "***" + server.takeLast(MASK_TAIL)
    }
    return if (':' in server && octets.size != 4) "[$host]:$port" else "$host:$port"
}

private const val MASK_MIN = 8
private const val MASK_HEAD = 3
private const val MASK_TAIL = 4

/**
 * One server as a card. At the start: its name, badges for what it is and its hidden address. At
 * the end: the delay in a round badge (tap to test, hold for the last test's time) with share,
 * edit and delete under it. The selected server's card is outlined in the accent color.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ServerRow(
    node: Node,
    badge: String?,
    selected: Boolean,
    delay: Delay?,
    testedAt: Long?,
    onSelect: () -> Unit,
    onTest: () -> Unit,
    onShare: (ShareAction) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val selectedLabel = stringResource(R.string.selected_server)
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(CARD_RADIUS)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(shape)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) scheme.secondary else scheme.outlineVariant, shape)
            .background(if (selected) scheme.secondaryContainer.copy(alpha = SELECTED_ALPHA) else scheme.surface)
            .semantics { if (selected) stateDescription = selectedLabel }
            .clickable(onClick = onSelect)
            .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(node.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                node.tags.forEachIndexed { index, tag -> Pill(tag, accent = index == 0) }
                if (badge != null) Pill(badge, accent = false, outlined = true)
            }
            Text(
                ltr(maskedAddress(node.server, node.port)),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LastTest(delay, testedAt) { PingBadge(delay, onClick = onTest) }
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                ShareButton(onShare)
                RowIcon(Icons.Rounded.Edit, R.string.edit, onEdit)
                RowIcon(Icons.Rounded.Delete, R.string.delete, onDelete)
            }
        }
    }
}

private val CARD_RADIUS = 14.dp
private const val SELECTED_ALPHA = 0.45f

/** Holding the badge tells when the server was last tested and how it went. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LastTest(delay: Delay?, testedAt: Long?, content: @Composable () -> Unit) {
    if (testedAt == null || delay == null || delay == Delay.Testing) return content()
    val outcome = when (delay) {
        Delay.Timeout -> stringResource(R.string.delay_timeout)
        Delay.Failed -> stringResource(R.string.delay_failed)
        is Delay.Ms -> stringResource(R.string.ms, delay.value)
        Delay.Testing -> ""
    }
    TooltipBox(
        TooltipDefaults.rememberPlainTooltipPositionProvider(),
        { PlainTooltip { Text(stringResource(R.string.last_tested, formatDateTime(testedAt), outcome)) } },
        rememberTooltipState(),
    ) { content() }
}

/** A small rounded label: the protocol in the accent color, the rest quiet. */
@Composable
fun Pill(text: String, accent: Boolean, outlined: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    Text(
        text,
        Modifier
            .clip(shape)
            .then(
                when {
                    outlined -> Modifier.border(1.dp, scheme.outlineVariant, shape)
                    accent -> Modifier.background(scheme.secondaryContainer)
                    else -> Modifier.background(scheme.surfaceContainerHigh)
                },
            )
            .padding(horizontal = 7.dp, vertical = 2.dp),
        color = if (accent) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
        fontSize = 11.sp,
        fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun RowIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: Int, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(34.dp)) { Icon(icon, stringResource(label), Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
fun DelayText(delay: Delay?) {
    val colors = MaterialTheme.kanki
    val (text, color) = when (delay) {
        null -> return
        Delay.Testing -> stringResource(R.string.delay_testing) to MaterialTheme.colorScheme.onSurfaceVariant
        Delay.Timeout -> stringResource(R.string.delay_timeout) to colors.delayBad
        Delay.Failed -> stringResource(R.string.delay_failed) to colors.delayBad
        is Delay.Ms -> stringResource(R.string.ms, delay.value) to colors.delay(delay.value)
    }
    Text(text, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall, color = color, maxLines = 1)
}

enum class ShareAction { QR, COPY, SEND, TEST }

@Composable
private fun ShareButton(onShare: (ShareAction) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        RowIcon(Icons.Rounded.Share, R.string.share) { open = true }
        DropdownMenu(open, { open = false }) {
            MenuItem(Icons.Rounded.QrCode2, R.string.share_qr) { open = false; onShare(ShareAction.QR) }
            MenuItem(Icons.Rounded.ContentCopy, R.string.copy_link) { open = false; onShare(ShareAction.COPY) }
            MenuItem(Icons.Rounded.Share, R.string.share_send) { open = false; onShare(ShareAction.SEND) }
            MenuItem(Icons.Rounded.Speed, R.string.test) { open = false; onShare(ShareAction.TEST) }
        }
    }
}

@Composable
fun MenuItem(icon: androidx.compose.ui.graphics.vector.ImageVector?, label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(
        { Text(stringResource(label)) },
        onClick,
        leadingIcon = icon?.let { { Icon(it, null) } },
        enabled = enabled,
    )
}

/** What a server row asks for that needs a dialog or another app. */
@Composable
fun ServerDialogs(model: MainViewModel, request: ServerRequest?, onDone: () -> Unit) {
    when (request) {
        null -> Unit
        is ServerRequest.Qr -> AlertDialog(
            onDone,
            title = { Text(request.node.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { QrImage(request.text) } },
            confirmButton = { TextButton(onDone) { Text(stringResource(R.string.close)) } },
        )
        is ServerRequest.Rename -> {
            var name by remember(request.node.id) { mutableStateOf(request.node.name) }
            AlertDialog(
                onDone,
                title = { Text(stringResource(R.string.rename)) },
                text = { OutlinedTextField(name, { name = it.take(MainViewModel.MAX_NAME) }, singleLine = true) },
                confirmButton = { TextButton({ model.rename(request.node, name); onDone() }, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) } },
                dismissButton = { TextButton(onDone) { Text(stringResource(R.string.cancel)) } },
            )
        }
        is ServerRequest.Delete -> AlertDialog(
            onDone,
            title = { Text(stringResource(R.string.delete_confirm, request.node.name)) },
            confirmButton = {
                TextButton({ model.delete(setOf(request.node.id)); onDone() }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onDone) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** A share menu choice: the QR code opens a dialog with [showQr], the rest act at once. */
fun share(context: Context, model: MainViewModel, node: Node, action: ShareAction, showQr: (String) -> Unit) {
    if (action == ShareAction.TEST) return model.test(setOf(node.id))
    model.shareText(node) { text ->
        when (action) {
            ShareAction.QR -> showQr(text)
            ShareAction.COPY -> {
                copySensitive(context, text)
                model.copied()
            }
            ShareAction.SEND -> context.startActivity(
                Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null),
            )
            ShareAction.TEST -> Unit
        }
    }
}

sealed interface ServerRequest {
    val node: Node

    /** [text] is what the code holds: the server's share link. */
    data class Qr(override val node: Node, val text: String) : ServerRequest
    data class Rename(override val node: Node) : ServerRequest
    data class Delete(override val node: Node) : ServerRequest
}

fun clipboardText(context: Context): String? =
    context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()

/** Copies [text] marked sensitive, so Android 13+ does not show a server key in its preview. */
fun copySensitive(context: Context, text: String, label: String = "KankiBox") {
    val clip = ClipData.newPlainText(label, text)
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

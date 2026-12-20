package app.kankibox.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import app.kankibox.ui.components.QrImage
import app.kankibox.ui.components.ltr
import app.kankibox.ui.theme.kanki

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

/** Protocol, transport and security on one line: `VLESS / ws / reality`. */
val Node.typeLine: String
    get() = buildList {
        add(protocolLabel)
        add(transport)
        if (security != "none") add(security)
    }.joinToString(" / ")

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

/** One server: selection bar, name with share/edit/delete, subscription and address, type and delay. */
@Composable
fun ServerRow(
    node: Node,
    badge: String?,
    selected: Boolean,
    delay: Delay?,
    onSelect: () -> Unit,
    onShare: (ShareAction) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val selectedLabel = stringResource(R.string.selected_server)
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .semantics { if (selected) stateDescription = selectedLabel }
            .clickable(onClick = onSelect),
    ) {
        Box(Modifier.width(10.dp).fillMaxHeight()) {
            if (selected) {
                Box(
                    Modifier
                        .padding(start = 6.dp, top = 10.dp, bottom = 10.dp)
                        .width(4.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.secondary),
                )
            }
        }
        Column(Modifier.weight(1f).padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(node.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                ShareButton(onShare)
                RowIcon(Icons.Rounded.Edit, R.string.rename, onEdit)
                RowIcon(Icons.Rounded.Delete, R.string.delete, onDelete)
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (badge != null) SubscriptionBadge(badge)
                Text(
                    ltr(maskedAddress(node.server, node.port)),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    node.typeLine,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.kanki.protocol,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                DelayText(delay)
            }
        }
    }
}

@Composable
private fun RowIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: Int, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(36.dp)) { Icon(icon, stringResource(label), Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
}

/** The first letter of the subscription a server came from, in a small circle. */
@Composable
private fun SubscriptionBadge(name: String) {
    Box(
        Modifier.size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.trim().take(1).uppercase().ifEmpty { "#" },
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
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

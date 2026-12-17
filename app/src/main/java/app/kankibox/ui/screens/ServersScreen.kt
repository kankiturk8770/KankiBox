package app.kankibox.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.app.Delay
import app.kankibox.model.Node
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.Page
import app.kankibox.ui.components.DelayBadge
import app.kankibox.ui.components.GlassCard
import app.kankibox.ui.components.NodeBadges
import app.kankibox.ui.components.QrImage
import app.kankibox.ui.components.tabBarClearance
import app.kankibox.ui.theme.Kanki

private enum class Sort(val label: Int) { ADDED(R.string.sort_added), NAME(R.string.sort_name), DELAY(R.string.sort_delay) }

@Composable
fun ServersScreen(model: MainViewModel, open: (Page) -> Unit) {
    val app by model.state.collectAsState()
    val delays by model.delays.collectAsState()
    val busy by model.busy.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf(Sort.ADDED) }
    var importing by remember { mutableStateOf(false) }
    var acting by remember { mutableStateOf<Node?>(null) }
    var sortMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }

    val groups = listOf(null to stringResource(R.string.group_all), Node.MANUAL to stringResource(R.string.group_manual)) +
        app.subscriptions.map { it.id to it.label }
    val shown = app.nodes
        .filter { group == null || it.group == group }
        .filter { query.isBlank() || it.name.contains(query, ignoreCase = true) || it.server.contains(query, ignoreCase = true) || it.protocolMatches(query) }
        .let { list ->
            when (sort) {
                Sort.ADDED -> list
                Sort.NAME -> list.sortedBy { it.name.lowercase() }
                Sort.DELAY -> list.sortedBy { (delays[it.id] as? Delay.Ms)?.value ?: Int.MAX_VALUE }
            }
        }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (searching) {
                OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text(stringResource(R.string.search)) })
            } else {
                Text(stringResource(R.string.tab_servers), Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                Text("${app.nodes.size}", color = Kanki.TextFaint, style = MaterialTheme.typography.titleMedium)
            }
            IconButton({ searching = !searching; if (!searching) query = "" }) { Icon(Icons.Rounded.Search, stringResource(R.string.search)) }
            Box {
                IconButton({ sortMenu = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, stringResource(R.string.sort)) }
                DropdownMenu(sortMenu, { sortMenu = false }) {
                    Sort.entries.forEach { option ->
                        DropdownMenuItem({ Text(stringResource(option.label)) }, { sort = option; sortMenu = false },
                            trailingIcon = { if (sort == option) Icon(Icons.Rounded.CheckCircle, null, tint = Kanki.Cyan) })
                    }
                }
            }
            Box {
                IconButton({ moreMenu = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
                DropdownMenu(moreMenu, { moreMenu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.subscriptions)) }, { moreMenu = false; open(Page.SUBSCRIPTIONS) })
                    DropdownMenuItem({ Text(stringResource(R.string.delete_dead)) }, { moreMenu = false; model.deleteDead() })
                    DropdownMenuItem({ Text(stringResource(R.string.delete_shown)) }, { moreMenu = false; model.delete(shown.map { it.id }.toSet()) })
                }
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(groups, key = { it.first ?: "" }) { (id, name) ->
                FilterChip(group == id, { group = id }, { Text(name, maxLines = 1) })
            }
        }
        Box(Modifier.weight(1f)) {
            if (app.nodes.isEmpty()) {
                EmptyServers(Modifier.align(Alignment.Center)) { importing = true }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = tabBarClearance(extra = 88.dp)),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(shown, key = { it.id }) { node ->
                        NodeRow(node, node.id == app.settings.selectedNodeId && !app.settings.autoSelect, delays[node.id], { model.select(node) }, { acting = node })
                    }
                }
            }
            Row(
                Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = tabBarClearance(extra = 4.dp)),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Fab(Icons.Rounded.Bolt, stringResource(R.string.test_all), busy = "test" in busy) { model.test(shown.map { it.id }.toSet()) }
                Fab(Icons.Rounded.Add, stringResource(R.string.add), busy = "import" in busy) { importing = true }
            }
        }
    }
    if (importing) ImportSheet(model, open, { importing = false })
    acting?.let { node -> NodeActions(model, node, { acting = null }) }
}

private fun Node.protocolMatches(query: String) = type.contains(query, ignoreCase = true) || transport.contains(query, ignoreCase = true)

@Composable
private fun NodeRow(node: Node, selected: Boolean, delay: Delay?, onSelect: () -> Unit, onMore: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth(), highlight = if (selected) Kanki.Accent else null, onClick = onSelect, onLongClick = onMore, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(node.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (selected) Kanki.Cyan else Kanki.Text)
                Text(node.server, style = MaterialTheme.typography.bodySmall, color = Kanki.TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                NodeBadges(node)
            }
            Column(horizontalAlignment = Alignment.End) {
                IconButton(onMore, Modifier.size(32.dp)) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more), tint = Kanki.TextFaint) }
                DelayBadge(delay)
            }
        }
    }
}

@Composable
private fun Fab(icon: ImageVector, label: String, busy: Boolean, onClick: () -> Unit) {
    GlassCard(Modifier.size(56.dp), highlight = Kanki.Accent, padding = 0.dp, onClick = if (busy) null else onClick) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) else Icon(icon, label, tint = Kanki.Cyan)
        }
    }
}

@Composable
private fun EmptyServers(modifier: Modifier, onAdd: () -> Unit) {
    Column(modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.empty_body), color = Kanki.TextDim, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(16.dp))
        TextButton(onAdd) { Text(stringResource(R.string.add)) }
    }
}

/** Every way in: clipboard, QR, file, subscription link, or typed text. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportSheet(model: MainViewModel, open: (Page) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf<String?>(null) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.importFile(uri)
        onDismiss()
    }
    ModalBottomSheet(onDismiss, containerColor = Kanki.Surface, scrimColor = Kanki.Black.copy(alpha = 0.6f)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.add), style = MaterialTheme.typography.titleLarge)
            when (mode) {
                "subscription" -> SubscriptionForm(onDone = { name, url -> model.addSubscription(name, url); onDismiss() })
                "text" -> TextForm(onDone = { text -> model.importText(text); onDismiss() })
                else -> {
                    SheetOption(Icons.Rounded.ContentPaste, R.string.import_clipboard, R.string.import_clipboard_hint) {
                        val text = clipboardText(context)
                        if (text.isNullOrBlank()) mode = "text" else { model.importText(text); onDismiss() }
                    }
                    SheetOption(Icons.Rounded.QrCodeScanner, R.string.import_qr, R.string.import_qr_hint) { onDismiss(); open(Page.SCAN) }
                    SheetOption(Icons.Rounded.Description, R.string.import_file, R.string.import_file_hint) { pickFile.launch(arrayOf("*/*")) }
                    SheetOption(Icons.Rounded.Subscriptions, R.string.import_subscription, R.string.import_subscription_hint) { mode = "subscription" }
                    SheetOption(Icons.Rounded.Link, R.string.import_text, R.string.import_text_hint) { mode = "text" }
                }
            }
        }
    }
}

@Composable
private fun SheetOption(icon: ImageVector, title: Int, hint: Int, onClick: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth(), onClick = onClick, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Kanki.Cyan)
            Spacer(Modifier.width(14.dp))
            Column {
                Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = Kanki.TextDim)
            }
        }
    }
}

@Composable
fun ColumnScope.SubscriptionForm(initialName: String = "", initialUrl: String = "", onDone: (String, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var url by rememberSaveable { mutableStateOf(initialUrl) }
    OutlinedTextField(name, { name = it.take(MainViewModel.MAX_NAME) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.name_optional)) }, singleLine = true)
    OutlinedTextField(url, { url = it.trim() }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.subscription_url)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
    TextButton({ onDone(name, url) }, Modifier.align(Alignment.End), enabled = url.startsWith("https://", ignoreCase = true)) { Text(stringResource(R.string.save)) }
}

@Composable
private fun ColumnScope.TextForm(onDone: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 160.dp), label = { Text(stringResource(R.string.import_text_label)) })
    TextButton({ onDone(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.import_action)) }
}

/** Test, share as link or QR, copy, rename, delete. */
@Composable
private fun NodeActions(model: MainViewModel, node: Node, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var view by remember { mutableStateOf("menu") }
    val shareText = node.link ?: node.proxy.toString()
    when (view) {
        "qr" -> AlertDialog(onDismiss, confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.close)) } },
            title = { Text(node.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }, text = { QrImage(shareText) }, containerColor = Kanki.Surface)
        "rename" -> {
            var name by remember { mutableStateOf(node.name) }
            AlertDialog(onDismiss, containerColor = Kanki.Surface, title = { Text(stringResource(R.string.rename)) },
                text = { OutlinedTextField(name, { name = it.take(MainViewModel.MAX_NAME) }, singleLine = true) },
                confirmButton = { TextButton({ model.rename(node, name); onDismiss() }, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) } },
                dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
        }
        "delete" -> AlertDialog(onDismiss, containerColor = Kanki.Surface, title = { Text(stringResource(R.string.delete_confirm, node.name)) },
            confirmButton = { TextButton({ model.delete(setOf(node.id)); onDismiss() }) { Text(stringResource(R.string.delete), color = Kanki.Red) } },
            dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
        else -> AlertDialog(onDismiss, containerColor = Kanki.Surface,
            title = { Text(node.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    // The full address is shown only here, on request; cards show the bare host.
                    Text("${node.server}:${node.port}", Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodySmall, color = Kanki.TextDim)
                    ActionItem(R.string.test) { model.test(setOf(node.id)); onDismiss() }
                    ActionItem(R.string.share_qr) { view = "qr" }
                    ActionItem(R.string.copy_link) { copy(context, shareText); onDismiss() }
                    ActionItem(R.string.share) {
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareText), null))
                        onDismiss()
                    }
                    ActionItem(R.string.rename) { view = "rename" }
                    ActionItem(R.string.delete) { view = "delete" }
                }
            },
            confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.close)) } })
    }
}

@Composable
private fun ActionItem(label: Int, onClick: () -> Unit) {
    TextButton(onClick, Modifier.fillMaxWidth()) { Text(stringResource(label), Modifier.fillMaxWidth()) }
}

private fun clipboardText(context: Context): String? =
    context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()

/** Copies [text], marked sensitive so Android 13+ does not preview the server key. */
private fun copy(context: Context, text: String) {
    val clip = ClipData.newPlainText("KankiBox", text)
    clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

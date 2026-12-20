package app.kankibox.ui.screens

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.app.Delay
import app.kankibox.model.Node
import app.kankibox.model.Subscription
import app.kankibox.store.choice
import app.kankibox.ui.Clipboard
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.Page
import app.kankibox.ui.components.DelayBadge
import app.kankibox.ui.components.GlassCard
import app.kankibox.ui.components.NodeBadges
import app.kankibox.ui.components.QrImage
import app.kankibox.ui.theme.Kanki

private enum class Sort(val label: Int) { ADDED(R.string.sort_added), NAME(R.string.sort_name), DELAY(R.string.sort_delay) }

/** The bulk deletions, each confirmed first. */
private enum class Bulk { DEAD, SHOWN }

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
    var bulk by remember { mutableStateOf<Bulk?>(null) }

    val groups = buildList {
        if (app.subscriptions.isNotEmpty()) {
            add(null to stringResource(R.string.group_all))
            if (app.nodes.any { it.group == Node.MANUAL }) add(Node.MANUAL to stringResource(R.string.group_manual))
            app.subscriptions.forEach { add(it.id to it.name) }
        }
    }
    val filter = group?.takeIf { id -> groups.any { it.first == id } }
    val shown = app.nodes
        .filter { filter == null || it.group == filter }
        .filter { query.isBlank() || it.name.contains(query, ignoreCase = true) || it.protocolMatches(query) }
        .let { list ->
            when (sort) {
                Sort.ADDED -> list
                Sort.NAME -> list.sortedBy { it.name.lowercase() }
                Sort.DELAY -> list.sortedBy { (delays[it.id] as? Delay.Ms)?.value ?: Int.MAX_VALUE }
            }
        }
    val choice = app.choice()
    val profileShown = app.subscriptions.firstOrNull { it.id == filter }?.takeIf { it.activeProfile != null }
    val testing = "test" in busy
    val dead = app.nodes.count { delays[it.id] == Delay.Timeout || delays[it.id] == Delay.Failed }
    val tested = shown.count { delays[it.id] != null }
    val left = shown.count { delays[it.id] == Delay.Testing }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Header(
            count = app.nodes.size,
            query = query,
            searching = searching,
            sort = sort,
            onQuery = { query = it },
            onSearch = { searching = !searching; if (!searching) query = "" },
            onSort = { sort = it },
        ) { close ->
            MenuItem(R.string.subscriptions) { close(); open(Page.Subscriptions) }
            HorizontalDivider(color = Kanki.Glass)
            MenuItem(R.string.copy_links, enabled = shown.isNotEmpty()) { close(); model.copyLinks(shown.map { it.id }.toSet()) }
            MenuItem(R.string.delete_duplicates, enabled = app.nodes.size > 1) { close(); model.deleteDuplicates() }
            MenuItem(R.string.delete_dead, enabled = dead > 0) { close(); bulk = Bulk.DEAD }
            MenuItem(R.string.delete_shown, enabled = shown.isNotEmpty(), color = Kanki.Red) { close(); bulk = Bulk.SHOWN }
        }
        if (testing && left > 0 && tested > 0) {
            LinearProgressIndicator({ 1f - left.toFloat() / tested }, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), color = Kanki.Cyan, trackColor = Kanki.Glass)
        }
        if (groups.isNotEmpty()) {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(groups, key = { it.first ?: "" }) { (id, name) ->
                    FilterChip(filter == id, { group = id }, { Text(name, maxLines = 1) })
                }
            }
        }
        Box(Modifier.weight(1f)) {
            if (app.nodes.isEmpty()) {
                EmptyServers(Modifier.align(Alignment.Center)) { importing = true }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 180.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    profileShown?.let { subscription ->
                        item(key = "groups") { GroupsEntry(subscription) { open(Page.Groups(subscription.id)) } }
                    }
                    items(shown, key = { it.id }) { node ->
                        NodeRow(node, node.id == choice.node?.id, delays[node.id], { model.select(node) }, { acting = node })
                    }
                }
            }
            Row(
                Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 20.dp, bottom = 96.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (shown.isNotEmpty()) Fab(Icons.Rounded.Bolt, stringResource(R.string.test_all), busy = testing) { model.test(shown.map { it.id }.toSet()) }
                Fab(Icons.Rounded.Add, stringResource(R.string.add), busy = "import" in busy) { importing = true }
            }
        }
    }
    if (importing) ImportSheet(model, open) { importing = false }
    acting?.let { node -> NodeActions(model, node) { acting = null } }
    bulk?.let { kind ->
        val count = if (kind == Bulk.DEAD) dead else shown.size
        AlertDialog(
            { bulk = null },
            containerColor = Kanki.Black,
            title = { Text(pluralStringResource(if (kind == Bulk.DEAD) R.plurals.confirm_delete_dead else R.plurals.confirm_delete_shown, count, count)) },
            confirmButton = {
                TextButton({
                    if (kind == Bulk.DEAD) model.deleteDead() else model.delete(shown.map { it.id }.toSet())
                    bulk = null
                }) { Text(stringResource(R.string.delete), color = Kanki.Red) }
            },
            dismissButton = { TextButton({ bulk = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private fun Node.protocolMatches(query: String) = type.contains(query, ignoreCase = true) || transport.contains(query, ignoreCase = true)

@Composable
private fun Header(
    count: Int,
    query: String,
    searching: Boolean,
    sort: Sort,
    onQuery: (String) -> Unit,
    onSearch: () -> Unit,
    onSort: (Sort) -> Unit,
    menu: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    var sortMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (searching) {
            OutlinedTextField(query, onQuery, Modifier.weight(1f), singleLine = true, placeholder = { Text(stringResource(R.string.search)) })
        } else {
            Text(stringResource(R.string.tab_servers), style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.width(10.dp))
            if (count > 0) Text("$count", Modifier.weight(1f), color = Kanki.TextFaint, style = MaterialTheme.typography.titleMedium) else Spacer(Modifier.weight(1f))
        }
        IconButton(onSearch) { Icon(if (searching) Icons.Rounded.Close else Icons.Rounded.Search, stringResource(R.string.search)) }
        Box {
            IconButton({ sortMenu = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, stringResource(R.string.sort)) }
            DropdownMenu(sortMenu, { sortMenu = false }) {
                Sort.entries.forEach { option ->
                    DropdownMenuItem({ Text(stringResource(option.label)) }, { onSort(option); sortMenu = false },
                        trailingIcon = { if (sort == option) Icon(Icons.Rounded.Check, null, tint = Kanki.Cyan) })
                }
            }
        }
        Box {
            IconButton({ moreMenu = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
            DropdownMenu(moreMenu, { moreMenu = false }) { menu { moreMenu = false } }
        }
    }
}

@Composable
private fun MenuItem(label: Int, enabled: Boolean = true, color: Color = Color.Unspecified, onClick: () -> Unit) {
    DropdownMenuItem({ Text(stringResource(label), color = if (enabled) color else Color.Unspecified) }, onClick, enabled = enabled)
}

@Composable
private fun NodeRow(node: Node, selected: Boolean, delay: Delay?, onSelect: () -> Unit, onMore: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth(), highlight = if (selected) Kanki.Accent else null, onClick = onSelect, onLongClick = onMore, padding = 0.dp) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(node.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (selected) Kanki.Cyan else Kanki.Text)
                Spacer(Modifier.height(7.dp))
                NodeBadges(node)
            }
            DelayBadge(delay)
            IconButton(onMore) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more), tint = Kanki.TextFaint) }
        }
    }
}

/** The way into a Clash profile's groups, above its servers. */
@Composable
private fun GroupsEntry(subscription: Subscription, onClick: () -> Unit) {
    val count = subscription.profile?.groups?.size ?: 0
    GlassCard(Modifier.fillMaxWidth(), onClick = onClick, padding = 0.dp) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AccountTree, null, tint = Kanki.Violet)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.groups), style = MaterialTheme.typography.titleSmall)
                Text(pluralStringResource(R.plurals.groups_count, count, count), style = MaterialTheme.typography.bodySmall, color = Kanki.TextDim)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Kanki.TextFaint)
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
        Text(stringResource(R.string.empty_body), color = Kanki.TextDim, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        TextButton(onAdd) { Text(stringResource(R.string.add)) }
    }
}

private enum class ImportMode { MENU, SUBSCRIPTION, TEXT }

/** Every way in: clipboard, QR, file, subscription link, or typed text. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportSheet(model: MainViewModel, open: (Page) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(ImportMode.MENU) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.importFile(uri)
        onDismiss()
    }
    ModalBottomSheet(onDismiss, containerColor = Kanki.Black, scrimColor = Kanki.Black.copy(alpha = 0.6f)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.add), style = MaterialTheme.typography.titleLarge)
            when (mode) {
                ImportMode.SUBSCRIPTION -> SubscriptionForm(onDone = { name, url -> model.addSubscription(name, url); onDismiss() })
                ImportMode.TEXT -> TextForm(onDone = { text -> model.importText(text); onDismiss() })
                ImportMode.MENU -> {
                    SheetOption(Icons.Rounded.ContentPaste, R.string.import_clipboard) {
                        val text = Clipboard.read(context)
                        if (text.isNullOrBlank()) mode = ImportMode.TEXT else { model.importText(text); onDismiss() }
                    }
                    SheetOption(Icons.Rounded.QrCodeScanner, R.string.import_qr) { onDismiss(); open(Page.Scan) }
                    SheetOption(Icons.Rounded.Subscriptions, R.string.import_subscription) { mode = ImportMode.SUBSCRIPTION }
                    SheetOption(Icons.Rounded.Description, R.string.import_file) { pickFile.launch(arrayOf("*/*")) }
                    SheetOption(Icons.Rounded.Edit, R.string.import_text) { mode = ImportMode.TEXT }
                }
            }
        }
    }
}

@Composable
private fun SheetOption(icon: ImageVector, title: Int, onClick: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth(), onClick = onClick, padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Kanki.Cyan)
            Spacer(Modifier.width(16.dp))
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun ColumnScope.SubscriptionForm(onDone: (String, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(url, { url = it.trim() }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.subscription_url)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
    OutlinedTextField(name, { name = it.take(MainViewModel.MAX_NAME) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.name_optional)) }, singleLine = true)
    TextButton({ onDone(name, url) }, Modifier.align(Alignment.End), enabled = url.startsWith("https://", ignoreCase = true)) { Text(stringResource(R.string.save)) }
}

@Composable
private fun ColumnScope.TextForm(onDone: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 160.dp), label = { Text(stringResource(R.string.import_text_label)) })
    TextButton({ onDone(text) }, Modifier.align(Alignment.End), enabled = text.isNotBlank()) { Text(stringResource(R.string.import_action)) }
}

private enum class ActionView { MENU, QR, RENAME, DELETE }

/** Test, share as link or QR, copy, rename, delete. */
@Composable
private fun NodeActions(model: MainViewModel, node: Node, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var view by remember { mutableStateOf(ActionView.MENU) }
    // Servers imported from YAML, JSON or .conf have no link of their own: the core writes one.
    val link by produceState(node.link, node.id) { if (value == null) value = model.linkOf(node) }
    val shareable = link
    when (view) {
        ActionView.QR -> AlertDialog(onDismiss, confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.close)) } },
            title = { Text(node.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }, text = { shareable?.let { QrImage(it) } }, containerColor = Kanki.Black)
        ActionView.RENAME -> {
            var name by remember { mutableStateOf(node.name) }
            AlertDialog(onDismiss, containerColor = Kanki.Black, title = { Text(stringResource(R.string.rename)) },
                text = { OutlinedTextField(name, { name = it.take(MainViewModel.MAX_NAME) }, singleLine = true) },
                confirmButton = { TextButton({ model.rename(node, name); onDismiss() }, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) } },
                dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
        }
        ActionView.DELETE -> AlertDialog(onDismiss, containerColor = Kanki.Black, title = { Text(stringResource(R.string.delete_confirm, node.name)) },
            confirmButton = { TextButton({ model.delete(setOf(node.id)); onDismiss() }) { Text(stringResource(R.string.delete), color = Kanki.Red) } },
            dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
        ActionView.MENU -> AlertDialog(onDismiss, containerColor = Kanki.Black,
            title = { Text(node.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    ActionItem(R.string.test) { model.test(setOf(node.id)); onDismiss() }
                    ActionItem(R.string.share_qr, enabled = shareable != null) { view = ActionView.QR }
                    ActionItem(R.string.copy_link, enabled = shareable != null) { shareable?.let { Clipboard.copy(context, it) }; onDismiss() }
                    ActionItem(R.string.share, enabled = shareable != null) {
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareable), null))
                        onDismiss()
                    }
                    ActionItem(R.string.rename) { view = ActionView.RENAME }
                    ActionItem(R.string.delete, color = Kanki.Red) { view = ActionView.DELETE }
                }
            },
            confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.close)) } })
    }
}

@Composable
private fun ActionItem(label: Int, enabled: Boolean = true, color: Color = Color.Unspecified, onClick: () -> Unit) {
    TextButton(onClick, Modifier.fillMaxWidth(), enabled = enabled) {
        Text(stringResource(label), Modifier.fillMaxWidth(), color = if (enabled) color else Color.Unspecified)
    }
}

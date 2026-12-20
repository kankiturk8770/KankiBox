package app.kankibox.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kankibox.R
import app.kankibox.app.Delay
import app.kankibox.editor.Family
import app.kankibox.editor.ProxyForms
import app.kankibox.model.Node
import app.kankibox.model.Subscription
import app.kankibox.store.AppState
import app.kankibox.store.choice
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.Page
import app.kankibox.vpn.VpnState
import kotlinx.coroutines.launch

private enum class Sort(val label: Int) { ADDED(R.string.sort_added), NAME(R.string.sort_name), DELAY(R.string.sort_delay) }

private enum class MainDialog { SUBSCRIPTION, TEXT, DELETE_SHOWN }

/** A tab of the server list: every server (null id), the ones added by hand, or one subscription's. */
private data class Group(val id: String?, val name: String)

/** The main screen: drawer, top bar, a tab per subscription, the server list and the status bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(model: MainViewModel, open: (Page) -> Unit, openGroups: (String) -> Unit, openEditor: (String) -> Unit, onConnect: () -> Unit) {
    val app by model.state.collectAsState()
    val vpn by model.vpn.collectAsState()
    val delays by model.delays.collectAsState()
    val testedAt by model.testedAt.collectAsState()
    val busy by model.busy.collectAsState()
    val traffic by model.traffic.collectAsState()
    val exit by model.exit.collectAsState()
    // Collected only while the screen is started, so the live test stops in the background.
    val linkDelay by model.connectionDelay.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)

    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf(Sort.ADDED) }
    var dialog by remember { mutableStateOf<MainDialog?>(null) }
    var request by remember { mutableStateOf<ServerRequest?>(null) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) model.importFile(uri) }

    val groups = groupsOf(app)
    val pager = rememberPagerState { groups.size }
    val current = groups.getOrElse(pager.currentPage.coerceAtMost(groups.lastIndex)) { groups.first() }
    val visible: (Group) -> List<Node> = { group -> visibleNodes(app, group, query, sort, delays) }
    // What traffic goes to: the selected server, auto, or in a Clash profile where its groups lead.
    val choice = app.choice()

    BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
    BackHandler(searching && !drawer.isOpen) { searching = false; query = "" }

    val importActions = ImportActions(
        clipboard = { clipboardText(context).let { text -> if (text.isNullOrBlank()) dialog = MainDialog.TEXT else model.importText(text) } },
        qr = { open(Page.SCAN) },
        file = { pickFile.launch(arrayOf("*/*")) },
        subscription = { dialog = MainDialog.SUBSCRIPTION },
        text = { dialog = MainDialog.TEXT },
        manual = { open(Page.ADD_SERVER) },
    )

    ModalNavigationDrawer(
        drawerContent = { MainDrawer { page -> scope.launch { drawer.close() }; open(page) } },
        drawerState = drawer,
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        if (searching) {
                            TextField(
                                query, { query = it },
                                Modifier.fillMaxWidth(),
                                placeholder = { Text(stringResource(R.string.search)) },
                                singleLine = true,
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                ),
                            )
                        } else {
                            Text(stringResource(R.string.app_name))
                        }
                    },
                    navigationIcon = {
                        if (searching) {
                            IconButton({ searching = false; query = "" }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
                        } else {
                            IconButton({ scope.launch { drawer.open() } }) { Icon(Icons.Rounded.Menu, stringResource(R.string.menu)) }
                        }
                    },
                    actions = {
                        if (searching) {
                            if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Rounded.Close, stringResource(R.string.clear)) }
                        } else {
                            val shown = visible(current)
                            IconButton({ model.test(shown.map(Node::id).toSet()) }, enabled = shown.isNotEmpty() && "test" !in busy) {
                                Icon(Icons.Rounded.Bolt, stringResource(R.string.test_all))
                            }
                            IconButton({ searching = true }) { Icon(Icons.Rounded.Search, stringResource(R.string.search)) }
                            AddMenu(importActions)
                            MoreMenu(
                                autoSelect = app.settings.autoSelect,
                                sort = sort,
                                hasServers = visible(current).isNotEmpty(),
                                hasSubscriptions = app.subscriptions.isNotEmpty(),
                                onAutoSelect = { model.setAutoSelect(!app.settings.autoSelect) },
                                onSort = { sort = it },
                                onUpdate = model::refreshAll,
                                onDeleteDead = model::deleteDead,
                                onDeleteDuplicates = model::deleteDuplicates,
                                onExport = { model.copyLinks(visible(current).map(Node::id).toSet()) },
                                onDeleteShown = { dialog = MainDialog.DELETE_SHOWN },
                            )
                        }
                    },
                )
            },
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                Column(Modifier.fillMaxSize()) {
                    if (busy.any { it == "test" || it == "import" || it.startsWith("refresh:") }) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    if (groups.size > 1) {
                        ScrollableTabRow(pager.currentPage.coerceAtMost(groups.lastIndex), edgePadding = 8.dp) {
                            groups.forEachIndexed { index, group ->
                                Tab(
                                    pager.currentPage == index,
                                    { scope.launch { pager.animateScrollToPage(index) } },
                                    text = { Text(group.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                )
                            }
                        }
                    }
                    if (app.nodes.isEmpty()) {
                        EmptyServers()
                    } else {
                        HorizontalPager(pager, Modifier.fillMaxSize(), key = { groups.getOrNull(it)?.id ?: ALL_KEY }) { index ->
                            val group = groups.getOrElse(index) { groups.first() }
                            val profile = app.subscriptions.firstOrNull { it.id == group.id && it.profile != null }
                            ServerPage(
                                nodes = visible(group),
                                badges = if (group.id == null) app.subscriptions.associate { it.id to it.name } else emptyMap(),
                                selectedId = choice.node?.id,
                                profile = profile,
                                onGroups = { profile?.let { openGroups(it.id) } },
                                delays = delays,
                                testedAt = testedAt,
                                searching = query.isNotBlank(),
                                onSelect = model::select,
                                onTest = { model.test(setOf(it.id)) },
                                onShare = { node, action -> share(context, model, node, action) { text -> request = ServerRequest.Qr(node, text) } },
                                onEdit = { openEditor(EditorTarget.of(it)) },
                                onDelete = { request = ServerRequest.Delete(it) },
                            )
                        }
                    }
                }
                StatusBar(
                    StatusInfo(
                        vpn = vpn,
                        serverName = if (choice.auto) stringResource(R.string.auto_select) else choice.node?.name ?: choice.target,
                        delay = if (vpn is VpnState.Connected) linkDelay else choice.node?.let { delays[it.id] },
                        traffic = traffic,
                        exit = exit,
                        probing = "exit" in busy,
                    ),
                    onTest = { if (vpn is VpnState.Connected) model.probeExit() else model.testSelected() },
                    onToggle = { if (vpn is VpnState.Connected) model.disconnect() else onConnect() },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    ServerDialogs(model, request) { request = null }
    when (dialog) {
        MainDialog.SUBSCRIPTION -> FormDialog(R.string.import_subscription, { dialog = null }) {
            SubscriptionForm { name, url -> model.addSubscription(name, url); dialog = null }
        }
        MainDialog.TEXT -> FormDialog(R.string.import_text, { dialog = null }) {
            TextForm { text -> model.importText(text); dialog = null }
        }
        MainDialog.DELETE_SHOWN -> {
            val shown = visible(current)
            AlertDialog(
                { dialog = null },
                title = { Text(pluralStringResource(R.plurals.delete_shown_confirm, shown.size, shown.size)) },
                confirmButton = {
                    TextButton({ model.delete(shown.map(Node::id).toSet()); dialog = null }) {
                        Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton({ dialog = null }) { Text(stringResource(R.string.cancel)) } },
            )
        }
        null -> Unit
    }
}

private const val ALL_KEY = "all"

@Composable
private fun groupsOf(app: AppState): List<Group> {
    val all = Group(null, stringResource(R.string.group_all))
    if (app.subscriptions.isEmpty()) return listOf(all)
    val manual = if (app.nodes.any { it.group == Node.MANUAL }) listOf(Group(Node.MANUAL, stringResource(R.string.group_manual))) else emptyList()
    return listOf(all) + manual + app.subscriptions.map { Group(it.id, it.name) }
}

private fun visibleNodes(app: AppState, group: Group, query: String, sort: Sort, delays: Map<String, Delay>): List<Node> {
    val text = query.trim()
    val list = app.nodes.filter { node ->
        (group.id == null || node.group == group.id) &&
            (text.isEmpty() || node.name.contains(text, true) || node.server.contains(text, true) || node.tags.any { it.contains(text, true) })
    }
    return when (sort) {
        Sort.ADDED -> list
        Sort.NAME -> list.sortedBy { it.name.lowercase() }
        Sort.DELAY -> list.sortedBy { (delays[it.id] as? Delay.Ms)?.value ?: Int.MAX_VALUE }
    }
}

@Composable
private fun ServerPage(
    nodes: List<Node>,
    badges: Map<String, String>,
    selectedId: String?,
    profile: Subscription?,
    onGroups: () -> Unit,
    delays: Map<String, Delay>,
    testedAt: Map<String, Long>,
    searching: Boolean,
    onSelect: (Node) -> Unit,
    onTest: (Node) -> Unit,
    onShare: (Node, ShareAction) -> Unit,
    onEdit: (Node) -> Unit,
    onDelete: (Node) -> Unit,
) {
    if (nodes.isEmpty()) {
        Text(
            stringResource(if (searching) R.string.no_matches else R.string.group_empty),
            Modifier.fillMaxWidth().padding(32.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        return
    }
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + STATUS_BAR_ROOM
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = bottom)) {
        if (profile != null) {
            item(key = GROUPS_KEY) {
                GroupsRow(profile, onGroups)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        items(nodes, key = { it.id }) { node ->
            ServerRow(
                node = node,
                badge = badges[node.group],
                selected = node.id == selectedId,
                delay = delays[node.id],
                testedAt = testedAt[node.id],
                onSelect = { onSelect(node) },
                onTest = { onTest(node) },
                onShare = { onShare(node, it) },
                onEdit = { onEdit(node) },
                onDelete = { onDelete(node) },
            )
        }
    }
}

private val STATUS_BAR_ROOM = 100.dp
private const val GROUPS_KEY = "groups"

/** A subscription that came as a Clash profile: its groups, rules and picks are one tap away. */
@Composable
private fun GroupsRow(profile: Subscription, onClick: () -> Unit) {
    val groups = profile.profile?.groups?.size ?: 0
    ListItem(
        headlineContent = { Text(stringResource(R.string.groups)) },
        supportingContent = {
            Text(
                if (profile.useProfile) pluralStringResource(R.plurals.groups_count, groups, groups) else stringResource(R.string.groups_off),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        leadingContent = { Icon(Icons.Rounded.AccountTree, null, tint = MaterialTheme.colorScheme.secondary) },
        trailingContent = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

/** Every way in: clipboard, QR, file, subscription link, typed text, or a server filled in by hand. */
private class ImportActions(
    val clipboard: () -> Unit,
    val qr: () -> Unit,
    val file: () -> Unit,
    val subscription: () -> Unit,
    val text: () -> Unit,
    val manual: () -> Unit,
)

@Composable
private fun AddMenu(actions: ImportActions) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(Icons.Rounded.Add, stringResource(R.string.add)) }
        DropdownMenu(open, { open = false }) {
            MenuItem(Icons.Rounded.QrCodeScanner, R.string.import_qr) { open = false; actions.qr() }
            MenuItem(Icons.Rounded.ContentPaste, R.string.import_clipboard) { open = false; actions.clipboard() }
            MenuItem(Icons.Rounded.Description, R.string.import_file) { open = false; actions.file() }
            MenuItem(Icons.Rounded.Subscriptions, R.string.import_subscription) { open = false; actions.subscription() }
            MenuItem(Icons.Rounded.EditNote, R.string.import_text) { open = false; actions.text() }
            HorizontalDivider()
            MenuItem(Icons.Rounded.Tune, R.string.add_manually) { open = false; actions.manual() }
        }
    }
}

@Composable
private fun MoreMenu(
    autoSelect: Boolean,
    sort: Sort,
    hasServers: Boolean,
    hasSubscriptions: Boolean,
    onAutoSelect: () -> Unit,
    onSort: (Sort) -> Unit,
    onUpdate: () -> Unit,
    onDeleteDead: () -> Unit,
    onDeleteDuplicates: () -> Unit,
    onExport: () -> Unit,
    onDeleteShown: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true; sorting = false }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
        DropdownMenu(open, { open = false }) {
            if (sorting) {
                Sort.entries.forEach { option ->
                    DropdownMenuItem(
                        { Text(stringResource(option.label)) },
                        { onSort(option); open = false },
                        leadingIcon = { RadioButton(sort == option, null) },
                    )
                }
                return@DropdownMenu
            }
            DropdownMenuItem(
                { Text(stringResource(R.string.auto_select_menu)) },
                { onAutoSelect(); open = false },
                leadingIcon = { Icon(Icons.Rounded.AutoMode, null) },
                trailingIcon = { Checkbox(autoSelect, null) },
            )
            MenuItem(Icons.AutoMirrored.Rounded.Sort, R.string.sort) { sorting = true }
            MenuItem(Icons.Rounded.Sync, R.string.update_subscriptions, enabled = hasSubscriptions) { open = false; onUpdate() }
            MenuItem(Icons.Rounded.ContentCopy, R.string.export_links, enabled = hasServers) { open = false; onExport() }
            HorizontalDivider()
            MenuItem(Icons.Rounded.RemoveCircleOutline, R.string.delete_dead) { open = false; onDeleteDead() }
            MenuItem(Icons.Rounded.FilterNone, R.string.delete_duplicates, enabled = hasServers) { open = false; onDeleteDuplicates() }
            MenuItem(Icons.Rounded.DeleteSweep, R.string.delete_shown, enabled = hasServers) { open = false; onDeleteShown() }
        }
    }
}

/**
 * The home screen before any server: what can be imported, nothing more (the buttons above add them).
 * The protocols are the add page's own forms, each one a type the core runs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyServers() {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.empty_protocols), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ProxyForms.families.forEach { (family, forms) ->
                forms.forEach { form -> Pill(form.title, accent = family != Family.OTHER, outlined = family == Family.OTHER) }
            }
        }
        Text(stringResource(R.string.empty_formats), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(
            stringResource(R.string.empty_formats_list),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun FormDialog(title: Int, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    AlertDialog(
        onDismiss,
        title = { Text(stringResource(title)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content) },
        confirmButton = {},
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ColumnScope.SubscriptionForm(onDone: (String, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(name, { name = it.take(MainViewModel.MAX_NAME) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.name_optional)) }, singleLine = true)
    OutlinedTextField(
        url, { url = it.trim() }, Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.subscription_url)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
    )
    TextButton({ onDone(name, url) }, Modifier.align(Alignment.End), enabled = url.startsWith("https://", ignoreCase = true)) { Text(stringResource(R.string.save)) }
}

@Composable
private fun ColumnScope.TextForm(onDone: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 160.dp), label = { Text(stringResource(R.string.import_text_label)) })
    TextButton({ onDone(text) }, Modifier.align(Alignment.End), enabled = text.isNotBlank()) { Text(stringResource(R.string.import_action)) }
}

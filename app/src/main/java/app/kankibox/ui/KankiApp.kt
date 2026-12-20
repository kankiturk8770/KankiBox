package app.kankibox.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.model.Language
import app.kankibox.ui.screens.AboutScreen
import app.kankibox.ui.screens.AddServerScreen
import app.kankibox.ui.screens.CustomRulesScreen
import app.kankibox.ui.screens.EditorTarget
import app.kankibox.ui.screens.GroupsScreen
import app.kankibox.ui.screens.LogsScreen
import app.kankibox.ui.screens.MainScreen
import app.kankibox.ui.screens.PerAppScreen
import app.kankibox.ui.screens.ScanScreen
import app.kankibox.ui.screens.ServerEditorScreen
import app.kankibox.ui.screens.ServicesScreen
import app.kankibox.ui.screens.SettingsScreen
import app.kankibox.ui.screens.SubscriptionsScreen
import app.kankibox.ui.theme.ThemeMode

/** Pages opened over the server list; back closes the top one. */
enum class Page { SUBSCRIPTIONS, PER_APP, SCAN, RULES, SETTINGS, LOGS, ABOUT, GROUPS, SERVICES, ADD_SERVER, EDITOR }

/** The theme and language, kept outside the sealed state; changing them is the activity's job. */
class UiChoices(val theme: ThemeMode, val onTheme: (ThemeMode) -> Unit, val language: Language, val onLanguage: (Language) -> Unit)

private val PageStackSaver = listSaver<SnapshotStateList<Page>, String>(
    save = { stack -> stack.map(Page::name) },
    restore = { names -> mutableStateListOf<Page>().apply { names.mapNotNullTo(this) { name -> Page.entries.firstOrNull { it.name == name } } } },
)

@Composable
fun KankiApp(model: MainViewModel, onConnect: () -> Unit, ui: UiChoices) {
    val pages = rememberSaveable(saver = PageStackSaver) { mutableStateListOf() }
    // Whose groups the GROUPS page shows: a subscription that came with a Clash profile.
    var groupsOf by rememberSaveable { mutableStateOf<String?>(null) }
    // What the EDITOR page edits: `type:<type>` for a new server, `node:<id>` for a saved one.
    var editorOf by rememberSaveable { mutableStateOf("") }
    // Each screen keeps its state (tab, search, scroll) while a page is open over it; a closed
    // page forgets its own, so it opens fresh next time.
    val states = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(model) { model.messages.collect { snackbar.showSnackbar(it) } }
    val open: (Page) -> Unit = { page -> if (pages.lastOrNull() != page) pages.add(page) }
    val close: () -> Unit = { pages.removeLastOrNull()?.let { states.removeState(it.name) } }
    val openGroups: (String) -> Unit = { id ->
        if (pages.lastOrNull() == Page.GROUPS && groupsOf != id) close()
        groupsOf = id
        open(Page.GROUPS)
    }
    // A protocol picked on the add page opens its form in place of that page.
    val openEditor: (String) -> Unit = { target ->
        if (pages.lastOrNull() == Page.EDITOR || pages.lastOrNull() == Page.ADD_SERVER) close()
        editorOf = target
        open(Page.EDITOR)
    }
    BackHandler(enabled = pages.isNotEmpty(), onBack = close)

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            val page = pages.lastOrNull()
            AnimatedContent(targetState = page, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "page") { shown ->
                states.SaveableStateProvider(shown?.name ?: MAIN) {
                    Screen(shown, model, ui, Navigation(open, openGroups, openEditor, close, groupsOf, editorOf), onConnect)
                }
            }
            // Above the status bar on the server list, at the bottom elsewhere.
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (page == null) 96.dp else 16.dp))
        }
    }
    ConfirmImport(model)
}

private const val MAIN = "main"

/**
 * How a screen moves: open a page, a profile's groups or the server editor, go back; [groupsOf] is
 * whose groups GROUPS shows, [editorOf] what EDITOR edits.
 */
private class Navigation(
    val open: (Page) -> Unit,
    val openGroups: (String) -> Unit,
    val openEditor: (String) -> Unit,
    val close: () -> Unit,
    val groupsOf: String?,
    val editorOf: String,
)

@Composable
private fun Screen(page: Page?, model: MainViewModel, ui: UiChoices, nav: Navigation, onConnect: () -> Unit) {
    val open = nav.open
    val close = nav.close
    when (page) {
        null -> MainScreen(model, open, nav.openGroups, nav.openEditor, onConnect)
        Page.SUBSCRIPTIONS -> SubscriptionsScreen(model, nav.openGroups, close)
        Page.PER_APP -> PerAppScreen(model, close)
        Page.SCAN -> ScanScreen(onResult = { text -> close(); model.importText(text) }, onClose = close)
        Page.RULES -> CustomRulesScreen(model, close)
        Page.SETTINGS -> SettingsScreen(model, ui, open, close)
        Page.LOGS -> LogsScreen(model, close)
        Page.ABOUT -> AboutScreen(close)
        Page.GROUPS -> GroupsScreen(model, nav.groupsOf, close)
        Page.SERVICES -> ServicesScreen(model, close)
        Page.ADD_SERVER -> AddServerScreen(onPick = { type -> nav.openEditor(EditorTarget.new(type)) }, onBack = close)
        Page.EDITOR -> ServerEditorScreen(model, nav.editorOf, close)
    }
}

/** Asks before adding what another app sent: a link, a subscription, shared text or a file. */
@Composable
private fun ConfirmImport(model: MainViewModel) {
    val pending by model.pending.collectAsState()
    val item = pending ?: return
    AlertDialog(
        model::dismissImport,
        title = { Text(stringResource(R.string.import_confirm_title)) },
        text = {
            Column {
                Text(stringResource(R.string.import_confirm_body), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(item.preview, Modifier.padding(top = 8.dp), maxLines = 6, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(model::confirmImport) { Text(stringResource(R.string.import_action)) } },
        dismissButton = { TextButton(model::dismissImport) { Text(stringResource(R.string.cancel)) } },
    )
}

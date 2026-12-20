package app.kankibox.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.automirrored.rounded.Subject
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.model.Language
import app.kankibox.ui.components.Backdrop
import app.kankibox.ui.screens.CustomRulesScreen
import app.kankibox.ui.screens.HomeScreen
import app.kankibox.ui.screens.LogsScreen
import app.kankibox.ui.screens.PerAppScreen
import app.kankibox.ui.screens.ScanScreen
import app.kankibox.ui.screens.ServersScreen
import app.kankibox.ui.screens.SettingsScreen
import app.kankibox.ui.screens.SubscriptionsScreen
import app.kankibox.ui.theme.Kanki

enum class Tab(val label: Int, val icon: ImageVector) {
    HOME(R.string.tab_home, Icons.Rounded.PowerSettingsNew),
    SERVERS(R.string.tab_servers, Icons.Rounded.Dns),
    SETTINGS(R.string.tab_settings, Icons.Rounded.Tune),
    LOGS(R.string.tab_logs, Icons.AutoMirrored.Rounded.Subject),
}

/** Screens opened over the tabs; back closes the top one. */
enum class Page { SUBSCRIPTIONS, PER_APP, SCAN, RULES }

@Composable
fun KankiApp(model: MainViewModel, onConnect: () -> Unit, onLanguage: (Language) -> Unit) {
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    val pages = remember { mutableStateListOf<Page>() }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(model) { model.messages.collect { snackbar.showSnackbar(it) } }
    BackHandler(enabled = pages.isNotEmpty() || tab != Tab.HOME) {
        if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex) else tab = Tab.HOME
    }
    val open: (Page) -> Unit = { pages.add(it) }
    val close: () -> Unit = { if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex) }

    Backdrop {
        val page = pages.lastOrNull()
        AnimatedContent(targetState = page to tab, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { (shown, current) ->
            Box(Modifier.fillMaxSize()) {
                when (shown) {
                    Page.SUBSCRIPTIONS -> SubscriptionsScreen(model, close)
                    Page.PER_APP -> PerAppScreen(model, close)
                    Page.SCAN -> ScanScreen(onResult = { text -> close(); model.importText(text) }, onClose = close)
                    Page.RULES -> CustomRulesScreen(model, close)
                    null -> when (current) {
                        Tab.HOME -> HomeScreen(model, onConnect, onServers = { tab = Tab.SERVERS })
                        Tab.SERVERS -> ServersScreen(model, open)
                        Tab.SETTINGS -> SettingsScreen(model, open, onLanguage)
                        Tab.LOGS -> LogsScreen(model)
                    }
                }
            }
        }
        if (page == null) {
            NavBar(tab, { tab = it }, Modifier.align(Alignment.BottomCenter))
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (page == null) 88.dp else 16.dp))
    }
    ConfirmImport(model)
}

/** Asks before adding what another app sent: a link, a subscription, shared text or a file. */
@Composable
private fun ConfirmImport(model: MainViewModel) {
    val pending by model.pending.collectAsState()
    val item = pending ?: return
    AlertDialog(
        model::dismissImport,
        containerColor = Kanki.Black,
        title = { Text(stringResource(R.string.import_confirm_title)) },
        text = {
            Column {
                Text(stringResource(R.string.import_confirm_body), color = Kanki.TextFaint)
                Text(item.preview, Modifier.padding(top = 8.dp), maxLines = 6, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(model::confirmImport) { Text(stringResource(R.string.import_action)) } },
        dismissButton = { TextButton(model::dismissImport) { Text(stringResource(R.string.cancel)) } },
    )
}

/** A floating glass tab bar. */
@Composable
private fun NavBar(selected: Tab, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(28.dp)
    Row(
        modifier
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(Kanki.GlassStrong.copy(alpha = 0.16f))
            .background(Kanki.Black.copy(alpha = 0.55f))
            .border(1.dp, Kanki.Edge, shape)
            .padding(6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Tab.entries.forEach { tab ->
            val active = tab == selected
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(22.dp))
                    .background(if (active) Kanki.GlassStrong else Kanki.Black.copy(alpha = 0f))
                    .clickable { onSelect(tab) }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(tab.icon, null, Modifier.size(22.dp), tint = if (active) Kanki.Cyan else Kanki.TextFaint)
                Text(
                    stringResource(tab.label),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) Kanki.Text else Kanki.TextFaint,
                )
            }
        }
    }
}

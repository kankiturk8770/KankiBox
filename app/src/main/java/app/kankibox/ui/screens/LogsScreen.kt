package app.kankibox.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kankibox.R
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.components.PageScaffold
import app.kankibox.ui.theme.kanki
import app.kankibox.util.AppLog

/** The lowest level a filter shows, with its label. */
private enum class LogFilter(val lowest: AppLog.Level, val label: Int) {
    ALL(AppLog.Level.DEBUG, R.string.log_filter_all),
    INFO(AppLog.Level.INFO, R.string.log_filter_info),
    WARN(AppLog.Level.WARN, R.string.log_filter_warn),
    ERROR(AppLog.Level.ERROR, R.string.log_filter_error),
}

/**
 * Everything the app and the core logged since the app started (and the last crash), newest at
 * the bottom. Copy sends it with addresses and keys hidden; share sends the diagnostics file
 * (`Diagnostics`): versions, what the core runs, settings in counts and the same hidden log.
 */
@Composable
fun LogsScreen(model: MainViewModel, onBack: () -> Unit) {
    val live by AppLog.all.collectAsState()
    var paused by rememberSaveable { mutableStateOf(false) }
    var frozen by remember { mutableStateOf<List<AppLog.Line>>(emptyList()) }
    var filter by rememberSaveable { mutableStateOf(LogFilter.ALL) }
    val context = LocalContext.current
    val list = rememberLazyListState()
    val shown = (if (paused) frozen else live).filter { it.level >= filter.lowest }
    // Keyed on the newest line, not the count: a full log keeps its size as lines arrive.
    LaunchedEffect(shown.lastOrNull(), paused) { if (!paused && shown.isNotEmpty()) list.scrollToItem(shown.lastIndex) }

    PageScaffold(
        stringResource(R.string.logs),
        onBack,
        actions = {
            IconButton({ paused = !paused; frozen = live }) {
                Icon(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, stringResource(if (paused) R.string.resume else R.string.pause))
            }
            FilterMenu(filter) { filter = it }
            IconButton({
                // Copied text can end up anywhere: addresses, links and keys are hidden as in the shared file.
                val clip = ClipData.newPlainText("KankiBox log", model.copyableLog(COPY_MAX_CHARS))
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                model.copied()
            }) { Icon(Icons.Rounded.ContentCopy, stringResource(R.string.copy)) }
            IconButton({
                model.shareDiagnostics { uri ->
                    val send = Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .putExtra(Intent.EXTRA_SUBJECT, "KankiBox diagnostics")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newRawUri("KankiBox log", uri)
                    context.startActivity(Intent.createChooser(send, null))
                }
            }) { Icon(Icons.Rounded.Share, stringResource(R.string.share_diagnostics)) }
            IconButton({ AppLog.clear(); frozen = emptyList() }) { Icon(Icons.Rounded.DeleteSweep, stringResource(R.string.clear)) }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (shown.isEmpty()) {
                Text(stringResource(R.string.logs_empty), Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // Log lines are English technical text: always left to right, also in Persian.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                SelectionContainer {
                    LazyColumn(
                        state = list,
                        contentPadding = PaddingValues(
                            start = 12.dp, end = 12.dp, top = 4.dp,
                            bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp,
                        ),
                    ) {
                        items(shown) { line -> LogLine(line) }
                    }
                }
            }
        }
    }
}

/** What the clipboard takes safely in one transaction; sharing as a file sends everything. */
private const val COPY_MAX_CHARS = 150_000

@Composable
private fun LogLine(line: AppLog.Line) {
    val colors = MaterialTheme.kanki
    val color: Color = when (line.level) {
        AppLog.Level.ERROR -> MaterialTheme.colorScheme.error
        AppLog.Level.WARN -> colors.warning
        AppLog.Level.INFO -> MaterialTheme.colorScheme.onSurface
        AppLog.Level.DEBUG -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(AppLog.format(line), Modifier.padding(vertical = 2.dp), color = color, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp)
}

@Composable
private fun FilterMenu(filter: LogFilter, onFilter: (LogFilter) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(Icons.Rounded.FilterList, stringResource(R.string.log_filter)) }
        DropdownMenu(open, { open = false }) {
            LogFilter.entries.forEach { option ->
                DropdownMenuItem({ Text(stringResource(option.label)) }, { onFilter(option); open = false }, leadingIcon = { RadioButton(filter == option, null) })
            }
        }
    }
}

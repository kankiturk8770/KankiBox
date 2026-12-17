package app.kankibox.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kankibox.R
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.components.tabBarClearance
import app.kankibox.ui.theme.Kanki

/** The core's live log, newest at the bottom; it follows only while this screen is open. */
@Composable
fun LogsScreen(model: MainViewModel) {
    val logs by model.logs.collectAsState()
    val paused by model.logsPaused.collectAsState()
    val list = rememberLazyListState()
    val context = LocalContext.current
    LaunchedEffect(model) { model.followLogs() }
    LaunchedEffect(logs.size) { if (logs.isNotEmpty() && !paused) list.scrollToItem(logs.lastIndex) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tab_logs), Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
            IconButton({ model.logsPaused.value = !paused }) {
                Icon(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, stringResource(if (paused) R.string.resume else R.string.pause))
            }
            IconButton({
                val text = logs.joinToString("\n") { "${it.level.uppercase()} ${it.text}" }
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("KankiBox log", text))
            }) { Icon(Icons.Rounded.ContentCopy, stringResource(R.string.copy)) }
            IconButton(model::clearLogs) { Icon(Icons.Rounded.DeleteSweep, stringResource(R.string.clear)) }
        }
        if (logs.isEmpty()) Text(stringResource(R.string.logs_empty), Modifier.padding(20.dp), color = Kanki.TextDim)
        LazyColumn(state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = tabBarClearance())) {
            items(logs) { entry ->
                Text(
                    entry.text,
                    Modifier.padding(vertical = 3.dp),
                    color = when (entry.level.lowercase()) {
                        "error" -> Kanki.Red
                        "warning", "warn" -> Kanki.Amber
                        "debug" -> Kanki.TextFaint
                        else -> Kanki.TextDim
                    },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
            }
        }
    }
}

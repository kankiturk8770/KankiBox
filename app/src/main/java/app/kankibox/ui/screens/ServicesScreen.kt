package app.kankibox.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.core.ServiceCheck
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.components.PageScaffold
import app.kankibox.ui.theme.kanki
import app.kankibox.vpn.VpnState

/** The core's service statuses (`crates/engine/src/probe/services.rs`) in four words. */
enum class ServiceState(val label: Int) {
    WORKS(R.string.service_ok),
    PARTLY(R.string.service_partial),
    BLOCKED(R.string.service_blocked),
    NO_ANSWER(R.string.service_no_answer),
    ;

    companion object {
        fun of(status: String): ServiceState = when (status) {
            "available" -> WORKS
            "restricted", "originals-only" -> PARTLY
            "unavailable", "blocked", "unsupported-region", "disallowed-isp", "coming-soon" -> BLOCKED
            else -> NO_ANSWER
        }
    }
}

/** Which everyday services answer through the running connection: ChatGPT, YouTube, Gemini… */
@Composable
fun ServicesScreen(model: MainViewModel, onBack: () -> Unit) {
    val vpn by model.vpn.collectAsState()
    val services by model.services.collectAsState()
    val busy by model.busy.collectAsState()
    val connected = vpn is VpnState.Connected
    val running = "services" in busy
    LaunchedEffect(connected) { if (connected && services.isEmpty()) model.checkServices() }

    PageScaffold(
        stringResource(R.string.services),
        onBack,
        actions = {
            if (running) {
                CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
            } else {
                IconButton(model::checkServices, enabled = connected) { Icon(Icons.Rounded.Refresh, stringResource(R.string.services_check)) }
            }
        },
    ) { padding ->
        if (!connected) {
            Text(
                stringResource(R.string.services_connect),
                Modifier.fillMaxWidth().padding(padding).padding(32.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            return@PageScaffold
        }
        val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = bottom)) {
            items(MainViewModel.SERVICES, key = { it }) { name ->
                ServiceRow(name, services[name], running)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun ServiceRow(name: String, check: ServiceCheck?, running: Boolean) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(serviceLabel(name), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        when {
            check != null -> {
                val state = ServiceState.of(check.status)
                if (state == ServiceState.WORKS && check.region.length == 2) {
                    val region = check.region.uppercase()
                    Text("${flag(region)} $region", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                }
                Text(stringResource(state.label), style = MaterialTheme.typography.labelLarge, color = colorOf(state))
            }
            running -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 1.5.dp)
        }
    }
}

@Composable
private fun colorOf(state: ServiceState): Color = when (state) {
    ServiceState.WORKS -> MaterialTheme.kanki.delayGood
    ServiceState.PARTLY -> MaterialTheme.kanki.delayFair
    ServiceState.BLOCKED -> MaterialTheme.kanki.delayBad
    ServiceState.NO_ANSWER -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun serviceLabel(name: String): String = when (name) {
    "google" -> stringResource(R.string.service_google)
    "youtube" -> stringResource(R.string.service_youtube)
    "chatgpt" -> stringResource(R.string.service_chatgpt)
    "gemini" -> stringResource(R.string.service_gemini)
    "claude" -> stringResource(R.string.service_claude)
    "github" -> stringResource(R.string.service_github)
    "netflix" -> stringResource(R.string.service_netflix)
    "spotify" -> stringResource(R.string.service_spotify)
    "discord" -> stringResource(R.string.service_discord)
    "tiktok" -> stringResource(R.string.service_tiktok)
    else -> name
}

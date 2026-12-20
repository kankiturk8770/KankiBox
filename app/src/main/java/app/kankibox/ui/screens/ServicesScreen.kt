package app.kankibox.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.core.ServiceCheck
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.components.Badge
import app.kankibox.ui.components.GlassCard
import app.kankibox.ui.components.PageBar
import app.kankibox.ui.components.RowDivider
import app.kankibox.ui.theme.Kanki
import app.kankibox.vpn.VpnState

/** What a service check means to a user: it works, partly, not here, or no answer. */
enum class ServiceState(val label: Int, val color: Color) {
    WORKS(R.string.service_ok, Kanki.Green),
    PARTLY(R.string.service_partial, Kanki.Amber),
    BLOCKED(R.string.service_blocked, Kanki.Red),
    NO_ANSWER(R.string.service_no_answer, Kanki.TextDim),
    ;

    companion object {
        /** The core's statuses (`crates/engine/src/probe/services.rs`) in four words. */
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

    Column(Modifier.fillMaxSize()) {
        PageBar(stringResource(R.string.services), onBack) {
            if (running) {
                CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
            } else {
                IconButton(model::checkServices, enabled = connected) { Icon(Icons.Rounded.Refresh, stringResource(R.string.check_tap)) }
            }
        }
        if (!connected) {
            Text(stringResource(R.string.services_connect), Modifier.fillMaxWidth().padding(24.dp), color = Kanki.TextDim, style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp)) {
            item {
                GlassCard(Modifier.fillMaxWidth(), padding = 0.dp) {
                    MainViewModel.SERVICES.forEachIndexed { index, name ->
                        if (index > 0) RowDivider()
                        ServiceRow(name, services[name], running)
                    }
                }
            }
        }
    }
}

@Composable
private fun ServiceRow(name: String, check: ServiceCheck?, running: Boolean) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(serviceLabel(name), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        when {
            check != null -> {
                val state = ServiceState.of(check.status)
                if (state == ServiceState.WORKS && check.region.length == 2) {
                    Text("${flag(check.region.uppercase())} ${check.region.uppercase()}".trim(), color = Kanki.TextDim, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.width(8.dp))
                }
                Badge(stringResource(state.label), state.color)
            }
            running -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 1.5.dp, color = Kanki.TextDim)
        }
    }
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

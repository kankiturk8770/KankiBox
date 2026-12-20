package app.kankibox.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.model.Subscription
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.Page
import app.kankibox.ui.components.GlassCard
import app.kankibox.ui.components.PageBar
import app.kankibox.ui.theme.Kanki
import app.kankibox.util.formatBytes
import java.text.DateFormat
import java.util.Date

@Composable
fun SubscriptionsScreen(model: MainViewModel, open: (Page) -> Unit, onBack: () -> Unit) {
    val app by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    var editing by remember { mutableStateOf<Subscription?>(null) }
    var deleting by remember { mutableStateOf<Subscription?>(null) }
    Column(Modifier.fillMaxSize()) {
        PageBar(stringResource(R.string.subscriptions), onBack) {
            if ("refresh:all" in busy) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            } else {
                IconButton(model::refreshAll, enabled = app.subscriptions.any { !it.isLocal }) { Icon(Icons.Rounded.Refresh, stringResource(R.string.update_all)) }
            }
        }
        if (app.subscriptions.isEmpty()) {
            Text(stringResource(R.string.no_subscriptions), Modifier.fillMaxWidth().align(Alignment.CenterHorizontally), color = Kanki.TextDim)
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(app.subscriptions, key = { it.id }) { subscription ->
                val count = app.nodes.count { it.group == subscription.id }
                SubscriptionCard(
                    subscription, count, "refresh:${subscription.id}" in busy,
                    onRefresh = { model.refresh(subscription.id) },
                    onEdit = { editing = subscription },
                    onDelete = { deleting = subscription },
                    onGroups = { open(Page.Groups(subscription.id)) },
                    onUseProfile = { on -> model.setUseProfile(subscription.id, on) },
                )
            }
        }
    }
    editing?.let { subscription ->
        var name by remember { mutableStateOf(subscription.name) }
        var url by remember { mutableStateOf(subscription.url) }
        var hours by remember { mutableStateOf(subscription.autoUpdateHours.toString()) }
        AlertDialog({ editing = null }, containerColor = Kanki.Black, title = { Text(stringResource(R.string.edit)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it.take(MainViewModel.MAX_NAME) }, label = { Text(stringResource(R.string.name)) }, singleLine = true)
                    if (!subscription.isLocal) {
                        OutlinedTextField(url, { url = it.trim() }, label = { Text(stringResource(R.string.subscription_url)) }, singleLine = true)
                        OutlinedTextField(hours, { hours = it.filter(Char::isDigit).take(4) }, label = { Text(stringResource(R.string.auto_update_hours)) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                }
            },
            confirmButton = {
                TextButton({ model.editSubscription(subscription.id, name, url, hours.toIntOrNull() ?: 0); editing = null }, enabled = subscription.isLocal || url.startsWith("https://", true)) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = { TextButton({ editing = null }) { Text(stringResource(R.string.cancel)) } })
    }
    deleting?.let { subscription ->
        AlertDialog({ deleting = null }, containerColor = Kanki.Black, title = { Text(stringResource(R.string.delete_confirm, subscription.name)) },
            text = { Text(stringResource(R.string.delete_subscription_body)) },
            confirmButton = { TextButton({ model.deleteSubscription(subscription.id); deleting = null }) { Text(stringResource(R.string.delete), color = Kanki.Red) } },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun SubscriptionCard(
    subscription: Subscription,
    count: Int,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onGroups: () -> Unit,
    onUseProfile: (Boolean) -> Unit,
) {
    GlassCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(subscription.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    buildString {
                        append(pluralStringResource(R.plurals.servers_count, count, count))
                        subscription.profile?.let { profile ->
                            append("   ·   ")
                            append(pluralStringResource(R.plurals.groups_count, profile.groups.size, profile.groups.size))
                        }
                        if (subscription.isLocal) append("   ·   ${stringResource(R.string.profile_local)}")
                    },
                    style = MaterialTheme.typography.bodySmall, color = Kanki.TextDim,
                )
            }
            when {
                subscription.isLocal -> Unit
                refreshing -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                else -> IconButton(onRefresh) { Icon(Icons.Rounded.Refresh, stringResource(R.string.update)) }
            }
            IconButton(onEdit) { Icon(Icons.Rounded.Edit, stringResource(R.string.edit)) }
            IconButton(onDelete) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete), tint = Kanki.Red) }
        }
        subscription.usage?.let { usage ->
            val used = usage.upload + usage.download
            Spacer(Modifier.height(8.dp))
            if (usage.total > 0) {
                LinearProgressIndicator({ (used.toFloat() / usage.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color = Kanki.Cyan, trackColor = Kanki.Glass)
                Spacer(Modifier.height(4.dp))
            }
            Text(
                buildString {
                    append(formatBytes(used))
                    if (usage.total > 0) append(" / ${formatBytes(usage.total)}")
                    if (usage.expire > 0) append("   ·   ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(usage.expire * 1000))}")
                },
                style = MaterialTheme.typography.bodySmall, color = Kanki.TextDim,
            )
        }
        if (subscription.profile != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.use_profile), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Kanki.TextDim)
                if (subscription.useProfile) TextButton(onGroups) { Text(stringResource(R.string.groups)) }
                Switch(subscription.useProfile, onUseProfile)
            }
        }
        if (subscription.updatedAt > 0 && !subscription.isLocal) {
            Text(stringResource(R.string.updated_at, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(subscription.updatedAt))),
                style = MaterialTheme.typography.bodySmall, color = Kanki.TextFaint)
        }
        subscription.lastError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Kanki.Red) }
    }
}

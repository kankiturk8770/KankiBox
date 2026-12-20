package app.kankibox.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.model.Subscription
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.components.PageScaffold
import app.kankibox.util.formatBytes
import java.text.DateFormat
import java.util.Date

@Composable
fun SubscriptionsScreen(model: MainViewModel, openGroups: (String) -> Unit, onBack: () -> Unit) {
    val app by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    var editing by remember { mutableStateOf<Subscription?>(null) }
    var deleting by remember { mutableStateOf<Subscription?>(null) }
    PageScaffold(
        stringResource(R.string.subscriptions),
        onBack,
        actions = {
            if ("refresh:all" in busy) {
                CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
            } else {
                IconButton(model::refreshAll, enabled = app.subscriptions.any { !it.isLocal }) { Icon(Icons.Rounded.Refresh, stringResource(R.string.update_all)) }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (app.subscriptions.isEmpty()) {
                Text(
                    stringResource(R.string.no_subscriptions),
                    Modifier.fillMaxWidth().padding(32.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            LazyColumn(contentPadding = PaddingValues(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp)) {
                items(app.subscriptions, key = { it.id }) { subscription ->
                    val count = app.nodes.count { it.group == subscription.id }
                    SubscriptionRow(
                        subscription, count, "refresh:${subscription.id}" in busy,
                        SubscriptionActions({ model.refresh(subscription.id) }, { openGroups(subscription.id) }, { editing = subscription }, { deleting = subscription }),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
    editing?.let { subscription ->
        var name by remember { mutableStateOf(subscription.name) }
        var url by remember { mutableStateOf(subscription.url) }
        var hours by remember { mutableStateOf(subscription.autoUpdateHours.toString()) }
        AlertDialog({ editing = null }, title = { Text(stringResource(R.string.edit)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it.take(MainViewModel.MAX_NAME) }, label = { Text(stringResource(R.string.name)) }, singleLine = true)
                    // A profile from a file has no link to edit, only its name.
                    if (!subscription.isLocal) {
                        OutlinedTextField(url, { url = it.trim() }, label = { Text(stringResource(R.string.subscription_url)) }, singleLine = true)
                        OutlinedTextField(hours, { hours = it.filter(Char::isDigit).take(4) }, label = { Text(stringResource(R.string.auto_update_hours)) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    { model.editSubscription(subscription.id, name, url, hours.toIntOrNull() ?: 0); editing = null },
                    enabled = subscription.isLocal || url.startsWith("https://", true),
                ) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = { TextButton({ editing = null }) { Text(stringResource(R.string.cancel)) } })
    }
    deleting?.let { subscription ->
        AlertDialog({ deleting = null }, title = { Text(stringResource(R.string.delete_confirm, subscription.name)) },
            text = { Text(stringResource(R.string.delete_subscription_body)) },
            confirmButton = { TextButton({ model.deleteSubscription(subscription.id); deleting = null }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

private class SubscriptionActions(val refresh: () -> Unit, val groups: () -> Unit, val edit: () -> Unit, val delete: () -> Unit)

@Composable
private fun SubscriptionRow(subscription: Subscription, count: Int, refreshing: Boolean, actions: SubscriptionActions) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val groups = subscription.profile?.groups?.size ?: 0
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(subscription.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(
                        pluralStringResource(R.plurals.servers_count, count, count),
                        if (groups > 0) pluralStringResource(R.plurals.groups_count, groups, groups) else null,
                        if (subscription.isLocal) stringResource(R.string.profile_local) else null,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = dim,
                )
            }
            when {
                subscription.isLocal -> Unit
                refreshing -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                else -> IconButton(actions.refresh) { Icon(Icons.Rounded.Refresh, stringResource(R.string.update)) }
            }
            IconButton(actions.edit) { Icon(Icons.Rounded.Edit, stringResource(R.string.edit)) }
            IconButton(actions.delete) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete)) }
        }
        if (groups > 0) {
            TextButton(actions.groups, contentPadding = PaddingValues(horizontal = 0.dp)) {
                Icon(Icons.Rounded.AccountTree, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (subscription.useProfile) R.string.groups else R.string.groups_off))
            }
        }
        subscription.usage?.let { usage ->
            val used = usage.upload + usage.download
            Spacer(Modifier.height(8.dp))
            if (usage.total > 0) {
                LinearProgressIndicator({ (used.toFloat() / usage.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.height(4.dp))
            }
            Text(
                buildString {
                    append(formatBytes(used))
                    if (usage.total > 0) append(" / ${formatBytes(usage.total)}")
                    if (usage.expire > 0) append("   ·   ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(usage.expire * 1000))}")
                },
                style = MaterialTheme.typography.bodySmall, color = dim,
            )
        }
        if (subscription.updatedAt > 0) {
            Text(stringResource(R.string.updated_at, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(subscription.updatedAt))),
                style = MaterialTheme.typography.bodySmall, color = dim)
        }
        subscription.lastError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

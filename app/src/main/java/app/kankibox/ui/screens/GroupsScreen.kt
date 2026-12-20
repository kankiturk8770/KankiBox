package app.kankibox.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kankibox.R
import app.kankibox.app.Delay
import app.kankibox.core.GroupInfo
import app.kankibox.model.ClashProfile
import app.kankibox.model.Node
import app.kankibox.model.Subscription
import app.kankibox.store.activeProfile
import app.kankibox.ui.MainViewModel
import app.kankibox.ui.components.PageScaffold
import app.kankibox.ui.components.RowDivider
import app.kankibox.ui.components.SwitchRow
import app.kankibox.vpn.VpnState
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** A group as the page shows it: what it holds and what it uses now (null while an automatic one has not decided). */
private data class GroupView(val name: String, val type: String, val now: String?, val members: List<String>)

/**
 * A Clash profile's groups, as Clash apps show them: tap a group to open it, tap a server or group
 * in a select group to pick it. While the profile runs, what each group uses comes live from the core.
 */
@Composable
fun GroupsScreen(model: MainViewModel, subscriptionId: String?, onBack: () -> Unit) {
    val app by model.state.collectAsState()
    val vpn by model.vpn.collectAsState()
    val live by model.liveGroups.collectAsState()
    val delays by model.delays.collectAsState()
    val busy by model.busy.collectAsState()
    val subscription = app.subscriptions.firstOrNull { it.id == subscriptionId && it.profile != null }
    val profile = subscription?.profile
    if (subscription == null || profile == null) {
        // The profile was removed (or the page came back after the app was closed without one).
        LaunchedEffect(subscriptionId) { onBack() }
        return
    }
    val own = app.nodes.filter { it.group == subscription.id }
    val byName = own.associateBy(Node::profileName)
    val running = vpn is VpnState.Connected && app.activeProfile()?.id == subscription.id
    val groups = profile.groups.filterNot { it.flag("hidden") }.mapNotNull { group ->
        val name = (group["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        view(name, group, subscription, live[name].takeIf { running })
    }
    var expanded by rememberSaveable(subscription.id) { mutableStateOf(profile.mainGroup) }

    PageScaffold(
        subscription.name,
        onBack,
        actions = {
            if ("test" in busy) {
                CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
            } else {
                IconButton({ model.test(own.map(Node::id).toSet()) }, enabled = own.isNotEmpty()) {
                    Icon(Icons.Rounded.Speed, stringResource(R.string.test_all))
                }
            }
        },
    ) { padding ->
        val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = bottom)) {
            item(key = "use") {
                SwitchRow(stringResource(R.string.use_profile), stringResource(R.string.use_profile_hint), subscription.useProfile) { on ->
                    model.setUseProfile(subscription.id, on)
                }
                RowDivider()
            }
            if (!subscription.useProfile) return@LazyColumn
            groups.forEach { group ->
                val open = expanded == group.name
                item(key = "g:${group.name}") {
                    GroupHeader(group, open) { expanded = if (open) null else group.name }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                if (open) {
                    items(group.members, key = { "m:${group.name}:$it" }) { member ->
                        MemberRow(
                            name = member,
                            now = groups.firstOrNull { it.name == member }?.now,
                            delay = byName[member]?.let { delays[it.id] },
                            current = member == group.now,
                            pickable = group.type == ClashProfile.SELECT,
                            onPick = { model.pick(subscription.id, group.name, member) },
                        )
                        HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

private fun view(name: String, group: JsonObject, subscription: Subscription, live: GroupInfo?): GroupView {
    val type = (group["type"] as? JsonPrimitive)?.contentOrNull.orEmpty().lowercase()
    if (live != null) return GroupView(name, type, live.now, live.members.distinct())
    val members = ClashProfile.membersOf(group).distinct()
    // Not running: a select group shows the pick it will start with; an automatic one decides once running.
    val now = if (type == ClashProfile.SELECT) subscription.picks[name]?.takeIf { it in members } ?: members.firstOrNull() else null
    return GroupView(name, type, now, members)
}

private fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true

@Composable
private fun GroupHeader(group: GroupView, open: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(group.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(groupTypeLabel(group.type), group.now).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MemberRow(name: String, now: String?, delay: Delay?, current: Boolean, pickable: Boolean, onPick: () -> Unit) {
    val modifier = if (pickable) Modifier.clickable(onClick = onPick) else Modifier
    Row(
        modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (pickable) {
            RadioButton(current, onPick)
        } else {
            // An automatic group picks by itself: only what it uses now is marked.
            Spacer(Modifier.width(12.dp))
            Icon(Icons.Rounded.Check, null, Modifier.size(24.dp), tint = if (current) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.surface)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            now?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        DelayText(delay)
    }
}

@Composable
private fun groupTypeLabel(type: String): String = when (type) {
    ClashProfile.SELECT -> stringResource(R.string.group_select)
    "url-test" -> stringResource(R.string.group_url_test)
    "fallback" -> stringResource(R.string.group_fallback)
    "load-balance" -> stringResource(R.string.group_load_balance)
    else -> type
}

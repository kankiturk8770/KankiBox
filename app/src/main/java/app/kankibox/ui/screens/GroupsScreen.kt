package app.kankibox.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import app.kankibox.ui.components.Badge
import app.kankibox.ui.components.DelayBadge
import app.kankibox.ui.components.GlassCard
import app.kankibox.ui.components.PageBar
import app.kankibox.ui.components.SwitchRow
import app.kankibox.ui.theme.Kanki
import app.kankibox.vpn.VpnState
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** One group as shown: its members and current pick, live from the core when this profile runs. */
private data class GroupView(val name: String, val type: String, val now: String?, val members: List<String>)

/**
 * The groups of a Clash profile, as Clash apps show them: each with what it uses now; a select
 * group's members can be picked. Picking runs this profile.
 */
@Composable
fun GroupsScreen(model: MainViewModel, subscriptionId: String, onBack: () -> Unit) {
    val app by model.state.collectAsState()
    val vpn by model.vpn.collectAsState()
    val live by model.liveGroups.collectAsState()
    val delays by model.delays.collectAsState()
    val busy by model.busy.collectAsState()
    val subscription = app.subscriptions.firstOrNull { it.id == subscriptionId }
    val profile = subscription?.profile
    if (subscription == null || profile == null) {
        LaunchedEffect(subscriptionId) { onBack() }
        return
    }
    val own = app.nodes.filter { it.group == subscriptionId }
    val byName = own.associateBy(Node::profileName)
    val running = vpn is VpnState.Connected && app.activeProfile()?.id == subscriptionId
    val groups = profile.groups.filterNot { it.flag("hidden") }.mapNotNull { group ->
        val name = (group["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        view(name, group, subscription, profile, live[name].takeIf { running })
    }
    var expanded by rememberSaveable(subscriptionId) { mutableStateOf(profile.mainGroup) }

    Column(Modifier.fillMaxSize()) {
        PageBar(subscription.name, onBack) {
            if ("test" in busy) {
                CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
            } else {
                IconButton({ model.test(own.map(Node::id).toSet()) }, enabled = own.isNotEmpty()) { Icon(Icons.Rounded.Bolt, stringResource(R.string.test_all)) }
            }
        }
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "use") {
                GlassCard(Modifier.fillMaxWidth(), padding = 0.dp) {
                    SwitchRow(stringResource(R.string.use_profile), stringResource(R.string.use_profile_hint), subscription.useProfile) { on ->
                        model.setUseProfile(subscriptionId, on)
                    }
                }
            }
            groups.forEach { group ->
                val open = expanded == group.name
                item(key = "g:${group.name}") {
                    GroupHeader(group, open, enabled = subscription.useProfile) { expanded = if (open) null else group.name }
                }
                if (open && subscription.useProfile) {
                    items(group.members, key = { "m:${group.name}:$it" }) { member ->
                        val node = byName[member]
                        val pickable = group.type == ClashProfile.SELECT
                        MemberRow(
                            name = member,
                            now = groups.firstOrNull { it.name == member }?.now,
                            delay = node?.let { delays[it.id] },
                            current = member == group.now,
                            onPick = if (pickable) ({ model.pick(subscriptionId, group.name, member) }) else null,
                        )
                    }
                }
            }
        }
    }
}

private fun view(name: String, group: JsonObject, subscription: Subscription, profile: ClashProfile, live: GroupInfo?): GroupView {
    val type = (group["type"] as? JsonPrimitive)?.contentOrNull.orEmpty().lowercase()
    if (live != null) return GroupView(name, type, live.now, live.members.distinct())
    val members = ClashProfile.membersOf(group).distinct()
    // Not running: a select group shows the pick it will start with; an automatic one decides once running.
    val now = if (type == ClashProfile.SELECT) subscription.picks[name]?.takeIf { it in members } ?: members.firstOrNull() else null
    return GroupView(name, type, now, members)
}

private fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true

@Composable
private fun GroupHeader(group: GroupView, open: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth(), highlight = if (open) Kanki.Accent else null, onClick = if (enabled) onToggle else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(group.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(8.dp))
                    Badge(groupTypeLabel(group.type), Kanki.Violet)
                }
                group.now?.let { now ->
                    Text(now, style = MaterialTheme.typography.bodySmall, color = Kanki.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (enabled) Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = Kanki.TextFaint)
        }
    }
}

@Composable
private fun MemberRow(name: String, now: String?, delay: Delay?, current: Boolean, onPick: (() -> Unit)?) {
    GlassCard(Modifier.fillMaxWidth().padding(start = 12.dp), highlight = if (current) Kanki.Accent else null, padding = 12.dp, onClick = onPick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (current) Kanki.Cyan else Kanki.Text)
                now?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Kanki.TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            DelayBadge(delay)
            if (current) Icon(Icons.Rounded.Check, null, Modifier.padding(start = 6.dp).size(18.dp), tint = Kanki.Cyan)
        }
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

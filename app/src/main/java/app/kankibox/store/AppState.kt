package app.kankibox.store

import app.kankibox.model.Node
import app.kankibox.model.Settings
import app.kankibox.model.Subscription
import app.kankibox.model.text
import kotlinx.serialization.Serializable
import java.util.UUID

/** Everything the app keeps between runs, saved as one sealed file. */
@Serializable
data class AppState(
    val version: Int = VERSION,
    val nodes: List<Node> = emptyList(),
    val subscriptions: List<Subscription> = emptyList(),
    val settings: Settings = Settings(),
) {
    companion object {
        const val VERSION = 1
    }
}

/** The subscription whose Clash profile runs: the selected server's, when it has a profile that is on. */
fun AppState.activeProfile(): Subscription? {
    val group = nodes.firstOrNull { it.id == settings.selectedNodeId }?.group ?: return null
    return subscriptions.firstOrNull { it.id == group && it.activeProfile?.groups?.isNotEmpty() == true }
}

/**
 * What traffic goes to, as chosen. Without a profile: the selected server, or [auto]. With one
 * ([profile]): where its main group leads, a server ([node]) or a group or built-in ([target]).
 */
data class Choice(val node: Node?, val target: String?, val profile: Subscription?, val auto: Boolean)

fun AppState.choice(): Choice {
    val active = activeProfile()
    val profile = active?.profile
    if (active == null || profile == null) {
        val auto = settings.autoSelect && nodes.size > 1
        val node = nodes.firstOrNull { it.id == settings.selectedNodeId } ?: nodes.firstOrNull()
        return Choice(if (auto) null else node, null, null, auto)
    }
    val target = profile.resolve(active.picks)
    val node = nodes.firstOrNull { it.group == active.id && it.profileName == target }
    return Choice(node, target.takeIf { node == null }, active, auto = false)
}
/**
 * Gives every server an id of its own: the first holder of an id keeps it (and with it the
 * selection), each later one gets a fresh id.
 */
fun AppState.withUniqueNodeIds(newId: () -> String = { UUID.randomUUID().toString() }): AppState {
    val seen = HashSet<String>()
    if (nodes.all { seen.add(it.id) }) return this
    seen.clear()
    return copy(nodes = nodes.map { node -> if (seen.add(node.id)) node else node.copy(id = newId()).also { seen.add(it.id) } })
}

/** A selection that names a server in [nodes]: the same one while it is there, else the first. */
fun Settings.withValidSelection(nodes: List<Node>): Settings =
    if (nodes.any { it.id == selectedNodeId }) this else copy(selectedNodeId = nodes.firstOrNull()?.id)

/** What a saved state needs before use: ids of their own and a selection that names a server. */
fun AppState.repaired(): AppState = withUniqueNodeIds().let { it.copy(settings = it.settings.withValidSelection(it.nodes)) }

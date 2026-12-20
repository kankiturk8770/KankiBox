package app.kankibox.store

import app.kankibox.model.Node
import app.kankibox.model.Settings
import app.kankibox.model.Subscription
import app.kankibox.model.text
import kotlinx.serialization.Serializable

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

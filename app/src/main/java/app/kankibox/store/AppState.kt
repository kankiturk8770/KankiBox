package app.kankibox.store

import app.kankibox.model.Node
import app.kankibox.model.Settings
import app.kankibox.model.Subscription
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

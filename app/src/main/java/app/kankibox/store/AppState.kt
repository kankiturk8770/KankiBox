package app.kankibox.store

import app.kankibox.model.Node
import app.kankibox.model.Settings
import app.kankibox.model.Subscription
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

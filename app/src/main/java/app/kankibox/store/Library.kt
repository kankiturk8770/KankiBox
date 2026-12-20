package app.kankibox.store

import app.kankibox.importer.FetchedSubscription
import app.kankibox.importer.Imported
import app.kankibox.model.ClashProfile
import app.kankibox.model.Node
import app.kankibox.model.Settings
import app.kankibox.model.Subscription
import app.kankibox.model.text
import kotlinx.serialization.json.JsonObject
import java.util.UUID

/**
 * Every change to servers, subscriptions and settings, as pure steps on [AppState] run through
 * [StateStore.update], so each one is saved whole or not at all.
 */
class Library(private val store: StateStore, private val now: () -> Long = System::currentTimeMillis) {
    val state get() = store.state

    /**
     * Adds [imported] to [group], leaving out any that is a server the group already has, or one
     * the same import lists twice, under whatever name: the same server as [deleteDuplicates] sees
     * it. Returns the servers added.
     */
    suspend fun addNodes(imported: List<Imported>, group: String = Node.MANUAL): List<Node> {
        val time = now()
        var added = emptyList<Node>()
        store.update { state ->
            val seen = state.nodes.filter { it.group == group }.mapTo(HashSet()) { it.proxy - "name" }
            added = imported.filter { seen.add(it.proxy - "name") }
                .map { Node(newId(), it.proxy.text("name").orEmpty(), it.proxy, group, time, it.link) }
            val nodes = state.nodes + added
            state.copy(nodes = nodes, settings = state.settings.withValidSelection(nodes))
        }
        return added
    }

    /** Renames or redefines a server; a changed definition drops the share link it was imported from, which no longer matches it. */
    suspend fun updateNode(id: String, name: String, proxy: JsonObject) {
        store.update { state ->
            state.copy(nodes = state.nodes.map { if (it.id == id) it.copy(name = name, proxy = proxy, link = it.link.takeIf { _ -> it.proxy == proxy }) else it })
        }
    }

    suspend fun deleteNodes(ids: Set<String>) {
        store.update { state ->
            val nodes = state.nodes.filterNot { it.id in ids }
            state.copy(nodes = nodes, settings = state.settings.withValidSelection(nodes))
        }
    }

    /**
     * Removes servers that are the same server under another name (v2rayNG's "remove duplicates").
     * The first of each set stays, or the selected one when it is among them. Returns how many went.
     */
    suspend fun deleteDuplicates(): Int {
        var removed = 0
        store.update { state ->
            val selected = state.settings.selectedNodeId
            val keep = state.nodes.groupBy { it.proxy - "name" }.values
                .mapTo(HashSet()) { same -> (same.firstOrNull { it.id == selected } ?: same.first()).id }
            val nodes = state.nodes.filter { it.id in keep }
            removed = state.nodes.size - nodes.size
            state.copy(nodes = nodes, settings = state.settings.withValidSelection(nodes))
        }
        return removed
    }

    /**
     * Selects a server. In a Clash profile that is on, the select groups from its main group down
     * to the server are pointed at it too, so the profile's default route reaches it.
     */
    suspend fun select(id: String) {
        store.update { state ->
            val node = state.nodes.firstOrNull { it.id == id } ?: return@update state
            val settings = state.settings.copy(selectedNodeId = id, autoSelect = false)
            val subscription = state.subscriptions.firstOrNull { it.id == node.group }
            val path = subscription?.activeProfile?.picksTo(node.profileName)
            if (path == null) {
                state.copy(settings = settings)
            } else {
                state.copy(settings = settings, subscriptions = state.subscriptions.map { if (it.id == node.group) it.copy(picks = it.picks + path) else it })
            }
        }
    }

    /**
     * Picks [member] in [group] of a Clash profile, and runs that profile if another server was
     * selected: its server the main group now leads to, or else its first.
     */
    suspend fun pick(subscriptionId: String, group: String, member: String) {
        store.update { state ->
            val subscription = state.subscriptions.firstOrNull { it.id == subscriptionId } ?: return@update state
            val profile = subscription.activeProfile ?: return@update state
            val picks = subscription.picks + (group to member)
            val own = state.nodes.filter { it.group == subscriptionId }
            val selected = state.settings.selectedNodeId?.takeIf { id -> own.any { it.id == id } }
                ?: profile.resolve(picks)?.let { target -> own.firstOrNull { it.profileName == target }?.id }
                ?: own.firstOrNull()?.id
                ?: return@update state
            state.copy(
                subscriptions = state.subscriptions.map { if (it.id == subscriptionId) it.copy(picks = picks) else it },
                settings = state.settings.copy(selectedNodeId = selected, autoSelect = false),
            )
        }
    }

    suspend fun setUseProfile(id: String, on: Boolean) {
        store.update { state -> state.copy(subscriptions = state.subscriptions.map { if (it.id == id) it.copy(useProfile = on) else it }) }
    }

    /**
     * Keeps a Clash profile imported from a file or pasted text, with its groups and rules, as a
     * subscription without a link: its servers form their own group.
     */
    suspend fun addProfile(name: String, imported: List<Imported>, profile: ClashProfile): Subscription {
        val time = now()
        val subscription = Subscription(newId(), name.trim().ifEmpty { "Profile" }, url = "", autoUpdateHours = 0, updatedAt = time, profile = profile)
        val added = imported.map { Node(newId(), it.proxy.text("name").orEmpty(), it.proxy, subscription.id, time, it.link) }
        store.update { state ->
            val nodes = state.nodes + added
            state.copy(nodes = nodes, subscriptions = state.subscriptions + subscription, settings = state.settings.withValidSelection(nodes))
        }
        return subscription
    }

    suspend fun updateSettings(transform: (Settings) -> Settings) {
        store.update { state -> state.copy(settings = transform(state.settings)) }
    }

    /** Adds a subscription named as [Subscription.nameFor] says, under the store's lock so two adds never share a `sub-N`. */
    suspend fun addSubscription(name: String, url: String): Subscription {
        val id = newId()
        val state = store.update { state ->
            val subscription = Subscription(id, Subscription.nameFor(name, url, state.subscriptions.map { it.name }), Subscription.withoutFragment(url))
            state.copy(subscriptions = state.subscriptions + subscription)
        }
        return state.subscriptions.first { it.id == id }
    }

    suspend fun editSubscription(id: String, name: String, url: String, autoUpdateHours: Int) {
        store.update { state ->
            state.copy(subscriptions = state.subscriptions.map {
                if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }, url = Subscription.withoutFragment(url), autoUpdateHours = autoUpdateHours) else it
            })
        }
    }

    suspend fun deleteSubscription(id: String) {
        store.update { state ->
            val nodes = state.nodes.filterNot { it.group == id }
            state.copy(nodes = nodes, subscriptions = state.subscriptions.filterNot { it.id == id }, settings = state.settings.withValidSelection(nodes))
        }
    }

    /**
     * Replaces a subscription's servers with a fresh download. A server that is still there keeps
     * its id, so the selected server stays selected across updates. Each old server is matched at
     * most once: panels often list several servers with the same name, host and port, and every
     * one of them must keep an id of its own.
     */
    suspend fun refreshed(id: String, fetched: FetchedSubscription, imported: List<Imported>, profile: ClashProfile?) {
        val time = now()
        store.update { state ->
            val old = state.nodes.filter { it.group == id }.groupBy(::identity).mapValues { (_, nodes) -> ArrayDeque(nodes) }
            val fresh = imported.map { (proxy, link) ->
                val name = proxy.text("name").orEmpty()
                val match = old[identity(proxy, name)]?.removeFirstOrNull()
                Node(match?.id ?: newId(), name, proxy, id, match?.addedAt ?: time, link)
            }
            val nodes = state.nodes.filterNot { it.group == id } + fresh
            state.copy(
                nodes = nodes,
                subscriptions = state.subscriptions.map {
                    if (it.id != id) {
                        it
                    } else {
                        it.copy(
                            updatedAt = time,
                            lastError = null,
                            usage = fetched.usage ?: it.usage,
                            autoUpdateHours = fetched.updateHours ?: it.autoUpdateHours,
                            profile = profile,
                        )
                    }
                },
                settings = state.settings.withValidSelection(nodes),
            )
        }
    }

    suspend fun refreshFailed(id: String, message: String) {
        store.update { state -> state.copy(subscriptions = state.subscriptions.map { if (it.id == id) it.copy(lastError = message) else it }) }
    }

    private fun identity(node: Node) = identity(node.proxy, node.name)

    private fun identity(proxy: JsonObject, name: String) = listOf(name, proxy.text("type"), proxy.text("server"), proxy.text("port"))

    private fun newId() = UUID.randomUUID().toString()

    /** The default name of a subscription: its host. The URL was validated before it got here. */
}

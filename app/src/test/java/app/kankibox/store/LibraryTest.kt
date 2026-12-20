package app.kankibox.store

import app.kankibox.importer.FetchedSubscription
import app.kankibox.importer.Imported
import app.kankibox.model.ClashProfile
import app.kankibox.model.Node
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

class LibraryTest {
    @get:Rule val temp = TemporaryFolder()
    private val sealer = SoftwareSealer()

    private fun store(file: File = File(temp.root, "state.bin")) = StateStore(file, sealer, Dispatchers.IO)

    /** A server of its own per [name] (its own key), unless [key] makes it another's twin. */
    private fun proxy(name: String, server: String = "203.0.113.1", port: Int = 443, key: String = name): JsonObject = buildJsonObject {
        put("name", name); put("type", "vless"); put("server", server); put("port", port)
        put("uuid", UUID.nameUUIDFromBytes(key.toByteArray()).toString())
    }

    @Test
    fun `changes are sealed on disk and read back by a new store`() = runBlocking {
        val file = File(temp.root, "state.bin")
        val library = Library(store(file))
        val added = library.addNodes(listOf(Imported(proxy("A"), "vless://a"), Imported(proxy("B"))))
        assertEquals(added.first().id, library.state.value.settings.selectedNodeId)
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("203.0.113.1"))

        val again = store(file).also { it.ensureLoaded() }
        assertEquals(listOf("A", "B"), again.state.value.nodes.map(Node::name))
        assertEquals("vless://a", again.state.value.nodes.first().link)
    }

    @Test
    fun `a subscription without a name is sub-N or its link's #name, and the #name leaves the link`() = runBlocking {
        val library = Library(store(), now = { 1_000 })
        assertEquals("sub-1", library.addSubscription("  ", "https://a.example.com/sub").name)
        assertEquals("sub-2", library.addSubscription("", "https://b.example.com/sub").name)
        val tagged = library.addSubscription("", "https://c.example.com/sub?token=x#My%20VPN%20%F0%9F%87%A9%F0%9F%87%AA")
        assertEquals("My VPN \uD83C\uDDE9\uD83C\uDDEA", tagged.name)
        assertEquals("https://c.example.com/sub?token=x", tagged.url)
        assertEquals("Work", library.addSubscription(" Work ", "https://d.example.com/sub#Ignored").name)
        assertEquals("100% fast", library.addSubscription("", "https://e.example.com/s#100% fast").name)
        library.deleteSubscription(library.state.value.subscriptions.first { it.name == "sub-1" }.id)
        // Numbers go on from the highest still in use, so a deleted sub-1 is not reused while sub-2 is there.
        assertEquals("sub-3", library.addSubscription("", "https://f.example.com/sub#").name)
        assertEquals(listOf("sub-2", "My VPN \uD83C\uDDE9\uD83C\uDDEA", "Work", "100% fast", "sub-3"), library.state.value.subscriptions.map { it.name })
    }

    @Test
    fun `a subscription refresh keeps the ids of servers that are still there`() = runBlocking {
        val library = Library(store(), now = { 1_000 })
        val sub = library.addSubscription("", "https://panel.example.com/sub/x")
        assertEquals("sub-1", sub.name)
        library.refreshed(sub.id, FetchedSubscription("", null, 6), listOf(Imported(proxy("A")), Imported(proxy("B"))), null)
        val keep = library.state.value.nodes.first { it.name == "B" }
        library.select(keep.id)

        library.refreshed(sub.id, FetchedSubscription("", null, null), listOf(Imported(proxy("B")), Imported(proxy("C"))), null)
        val state = library.state.value
        assertEquals(listOf("B", "C"), state.nodes.map(Node::name))
        assertEquals(keep.id, state.nodes.first().id)
        assertEquals(keep.id, state.settings.selectedNodeId)
        assertEquals("sub-1", state.subscriptions.single().name)
        assertEquals(6, state.subscriptions.single().autoUpdateHours)
    }

    @Test
    fun `servers sharing name, server and port keep distinct ids across refreshes`() = runBlocking {
        val library = Library(store())
        val sub = library.addSubscription("S", "https://panel.example.com/sub/x")
        // Panels name several inbounds of one host alike; only their paths or keys differ.
        val twins = listOf(Imported(proxy("DE")), Imported(proxy("DE")), Imported(proxy("DE", port = 8443)))
        library.refreshed(sub.id, FetchedSubscription("", null, null), twins, null)
        val first = library.state.value.nodes.map(Node::id)
        assertEquals(3, first.toSet().size)

        library.refreshed(sub.id, FetchedSubscription("", null, null), twins, null)
        library.refreshed(sub.id, FetchedSubscription("", null, null), twins, null)
        assertEquals(first, library.state.value.nodes.map(Node::id))
    }

    @Test
    fun `a saved state with repeated ids is repaired on load`() = runBlocking {
        val file = File(temp.root, "state.bin")
        val node = Node("same", "DE", proxy("DE"))
        val broken = AppState(nodes = listOf(node, node.copy(name = "DE 2"), node.copy(id = "other")), settings = app.kankibox.model.Settings(selectedNodeId = "same"))
        file.writeBytes(sealer.seal(app.kankibox.core.CoreJson.encodeToString(AppState.serializer(), broken).toByteArray()))

        val loaded = store(file).also { it.ensureLoaded() }.state.value
        assertEquals(3, loaded.nodes.map(Node::id).toSet().size)
        assertEquals(listOf("same", "other"), listOf(loaded.nodes[0].id, loaded.nodes[2].id))
        assertEquals("same", loaded.settings.selectedNodeId)
        // The repair is saved, so the next start reads the same ids.
        assertEquals(loaded.nodes, store(file).also { it.ensureLoaded() }.state.value.nodes)
    }

    @Test
    fun `deleting the selected server selects another, deleting a subscription removes its servers`() = runBlocking {
        val library = Library(store())
        val manual = library.addNodes(listOf(Imported(proxy("M"))))
        val sub = library.addSubscription("S", "https://example.com/s")
        library.refreshed(sub.id, FetchedSubscription("", null, null), listOf(Imported(proxy("S1"))), null)
        library.select(library.state.value.nodes.first { it.name == "S1" }.id)
        library.deleteSubscription(sub.id)
        assertEquals(listOf("M"), library.state.value.nodes.map(Node::name))
        assertEquals(manual.single().id, library.state.value.settings.selectedNodeId)
        library.deleteNodes(setOf(manual.single().id))
        assertNull(library.state.value.settings.selectedNodeId)
    }

    @Test
    fun `removing duplicates keeps one of each server and the selected copy`() = runBlocking {
        val library = Library(store())
        // A subscription keeps its list as the provider sends it, twins included.
        val sub = library.addSubscription("S", "https://example.com/s")
        library.refreshed(
            sub.id,
            FetchedSubscription("", null, null),
            listOf(Imported(proxy("A")), Imported(proxy("B", server = "203.0.113.2")), Imported(proxy("A copy", key = "A")), Imported(proxy("A port", port = 8443, key = "A"))),
            null,
        )
        val added = library.state.value.nodes
        library.select(added[2].id)

        assertEquals(1, library.deleteDuplicates())

        val state = library.state.value
        assertEquals(listOf("B", "A copy", "A port"), state.nodes.map(Node::name))
        assertEquals(added[2].id, state.settings.selectedNodeId)
        assertEquals(0, library.deleteDuplicates())
    }

    @Test
    fun `an import leaves out servers the list already has and twins within it`() = runBlocking {
        val library = Library(store())
        val first = library.addNodes(listOf(Imported(proxy("A")), Imported(proxy("A again", key = "A")), Imported(proxy("B"))))
        assertEquals(listOf("A", "B"), first.map(Node::name))
        // The same server under another name is still the same server; another port is not.
        val second = library.addNodes(listOf(Imported(proxy("A renamed", key = "A")), Imported(proxy("A port", port = 8443, key = "A"))))
        assertEquals(listOf("A port"), second.map(Node::name))
        // A subscription's copy does not hold a manual one back: a refresh may drop it at any time.
        val sub = library.addSubscription("S", "https://example.com/s")
        library.refreshed(sub.id, FetchedSubscription("", null, null), listOf(Imported(proxy("C"))), null)
        assertEquals(listOf("C"), library.addNodes(listOf(Imported(proxy("C")))).map(Node::name))
        assertEquals(listOf("A", "B", "A port", "C", "C"), library.state.value.nodes.map(Node::name))
        assertEquals(emptyList<Node>(), library.addNodes(listOf(Imported(proxy("B")))))
    }

    private val profile = ClashProfile(
        groups = listOf(
            buildJsonObject { put("name", "Proxy"); put("type", "select"); put("proxies", buildJsonArray { add("Auto"); add("Pick") }) },
            buildJsonObject { put("name", "Auto"); put("type", "url-test"); put("proxies", buildJsonArray { add("A"); add("B") }) },
            buildJsonObject { put("name", "Pick"); put("type", "select"); put("proxies", buildJsonArray { add("A"); add("B") }) },
        ),
        rules = listOf("MATCH,Proxy"),
    )

    @Test
    fun `a clash profile from a file is kept with its servers, and selecting one points its groups at it`() = runBlocking {
        val library = Library(store(), now = { 5_000 })
        val manual = library.addNodes(listOf(Imported(proxy("M")))).single()
        val local = library.addProfile("work", listOf(Imported(proxy("A")), Imported(proxy("B"))), profile)
        val state = library.state.value
        assertTrue(local.isLocal)
        assertEquals(0, local.autoUpdateHours)
        assertEquals(listOf(local.id, local.id), state.nodes.filter { it.group != Node.MANUAL }.map(Node::group))
        assertEquals("the first import stays selected", manual.id, state.settings.selectedNodeId)
        assertNull(state.activeProfile())

        val b = state.nodes.first { it.name == "B" }
        library.select(b.id)
        val selected = library.state.value
        assertEquals(local.id, selected.activeProfile()?.id)
        assertEquals(mapOf("Proxy" to "Pick", "Pick" to "B"), selected.subscriptions.single().picks)
        assertEquals(b.id, selected.choice().node?.id)
    }

    @Test
    fun `picking in a profile's group runs that profile and keeps the pick across a refresh`() = runBlocking {
        val library = Library(store())
        val manual = library.addNodes(listOf(Imported(proxy("M")))).single()
        val sub = library.addSubscription("S", "https://example.com/s")
        library.refreshed(sub.id, FetchedSubscription("", null, null), listOf(Imported(proxy("A")), Imported(proxy("B"))), profile)
        assertEquals(manual.id, library.state.value.settings.selectedNodeId)

        library.pick(sub.id, "Proxy", "Auto")
        var state = library.state.value
        assertEquals(sub.id, state.activeProfile()?.id)
        assertEquals("Auto", state.choice().target)
        assertNull(state.choice().node)

        library.refreshed(sub.id, FetchedSubscription("", null, null), listOf(Imported(proxy("A")), Imported(proxy("B"))), profile)
        state = library.state.value
        assertEquals(mapOf("Proxy" to "Auto"), state.subscriptions.single().picks)
        assertEquals(sub.id, state.activeProfile()?.id)

        library.setUseProfile(sub.id, false)
        assertNull(library.state.value.activeProfile())
        // A pick in a profile that is off changes nothing.
        library.pick(sub.id, "Proxy", "Pick")
        assertEquals(mapOf("Proxy" to "Auto"), library.state.value.subscriptions.single().picks)
    }

    @Test
    fun `a first subscription selects its first server, as adding servers by hand does`() = runBlocking {
        val library = Library(store())
        val sub = library.addSubscription("S", "https://example.com/s")
        library.refreshed(sub.id, FetchedSubscription("", null, null), listOf(Imported(proxy("S1")), Imported(proxy("S2"))), null)
        val state = library.state.value
        assertEquals(state.nodes.first().id, state.settings.selectedNodeId)
    }

    @Test
    fun `a saved state with servers but no selection selects the first on load`() = runBlocking {
        val file = File(temp.root, "state.bin")
        val saved = AppState(nodes = listOf(Node("a", "A", proxy("A")), Node("b", "B", proxy("B"))))
        file.writeBytes(sealer.seal(app.kankibox.core.CoreJson.encodeToString(AppState.serializer(), saved).toByteArray()))
        assertEquals("a", store(file).also { it.ensureLoaded() }.state.value.settings.selectedNodeId)
    }

    @Test
    fun `an edited server drops the share link it no longer matches, a rename keeps it`() = runBlocking {
        val library = Library(store())
        val node = library.addNodes(listOf(Imported(proxy("A"), "vless://a"))).single()
        library.updateNode(node.id, "Home", node.proxy)
        assertEquals("vless://a", library.state.value.nodes.single().link)
        library.updateNode(node.id, "Home", proxy("A", port = 8443))
        assertNull(library.state.value.nodes.single().link)
        assertEquals("Home", library.state.value.nodes.single().name)
    }

    @Test
    fun `selecting an id that does not exist changes nothing`() = runBlocking {
        val library = Library(store())
        val node = library.addNodes(listOf(Imported(proxy("A")))).single()
        library.select("not-an-id")
        assertEquals(node.id, library.state.value.settings.selectedNodeId)
    }

    @Test
    fun `concurrent updates are all kept`() = runBlocking {
        val library = Library(store())
        (1..40).map { i -> async(Dispatchers.Default) { library.addNodes(listOf(Imported(proxy("N$i")))) } }.awaitAll()
        assertEquals(40, library.state.value.nodes.size)
        val reread = store().also { it.ensureLoaded() }
        assertEquals(40, reread.state.value.nodes.size)
    }

    @Test
    fun `an unreadable file is set aside and the app starts empty`() = runBlocking {
        val file = File(temp.root, "state.bin")
        file.writeBytes(ByteArray(64) { 7 })
        val store = store(file)
        store.ensureLoaded()
        assertTrue(store.state.value.nodes.isEmpty())
        assertNotNull(store.loadProblem)
        assertTrue(File(temp.root, "state.bin.unreadable").exists())
        assertFalse(file.exists())
    }

    @Test
    fun `atomic write leaves no temp file behind`() {
        val file = File(temp.root, "sub/dir/x.bin")
        file.writeAtomically(byteArrayOf(1, 2, 3))
        file.writeAtomically(byteArrayOf(4))
        assertEquals(listOf<Byte>(4), file.readBytes().toList())
        assertEquals(listOf("x.bin"), file.parentFile!!.list()!!.toList())
    }
}

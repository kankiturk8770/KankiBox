package app.kankibox.store

import app.kankibox.importer.FetchedSubscription
import app.kankibox.importer.Imported
import app.kankibox.model.Node
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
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
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/** The Keystore sealer's format with a software key: the same AES-GCM, minus the hardware. */
private class SoftwareSealer : Sealer {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    override fun seal(plain: ByteArray): ByteArray {
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv)) }
        return iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        if (sealed.size < 28) throw GeneralSecurityException("short")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, 12)) }
        return cipher.doFinal(sealed, 12, sealed.size - 12)
    }
}

class LibraryTest {
    @get:Rule val temp = TemporaryFolder()
    private val sealer = SoftwareSealer()

    private fun store(file: File = File(temp.root, "state.bin")) = StateStore(file, sealer, Dispatchers.IO)

    private fun proxy(name: String, server: String = "203.0.113.1", port: Int = 443): JsonObject = buildJsonObject {
        put("name", name); put("type", "vless"); put("server", server); put("port", port)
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
    fun `a subscription refresh keeps the ids of servers that are still there`() = runBlocking {
        val library = Library(store(), now = { 1_000 })
        val sub = library.addSubscription("", "https://panel.example.com/sub/x")
        assertEquals("panel.example.com", sub.name)
        library.refreshed(sub.id, FetchedSubscription("", "Panel", null, 6), listOf(Imported(proxy("A")), Imported(proxy("B"))))
        val keep = library.state.value.nodes.first { it.name == "B" }
        library.select(keep.id)

        library.refreshed(sub.id, FetchedSubscription("", null, null, null), listOf(Imported(proxy("B")), Imported(proxy("C"))))
        val state = library.state.value
        assertEquals(listOf("B", "C"), state.nodes.map(Node::name))
        assertEquals(keep.id, state.nodes.first().id)
        assertEquals(keep.id, state.settings.selectedNodeId)
        assertEquals("Panel", state.subscriptions.single().name)
        assertEquals(6, state.subscriptions.single().autoUpdateHours)
    }

    @Test
    fun `servers sharing name, server and port keep distinct ids across refreshes`() = runBlocking {
        val library = Library(store())
        val sub = library.addSubscription("S", "https://panel.example.com/sub/x")
        // Panels name several inbounds of one host alike; only their paths or keys differ.
        val twins = listOf(Imported(proxy("DE")), Imported(proxy("DE")), Imported(proxy("DE", port = 8443)))
        library.refreshed(sub.id, FetchedSubscription("", null, null, null), twins)
        val first = library.state.value.nodes.map(Node::id)
        assertEquals(3, first.toSet().size)

        library.refreshed(sub.id, FetchedSubscription("", null, null, null), twins)
        library.refreshed(sub.id, FetchedSubscription("", null, null, null), twins)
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
        library.refreshed(sub.id, FetchedSubscription("", null, null, null), listOf(Imported(proxy("S1"))))
        library.select(library.state.value.nodes.first { it.name == "S1" }.id)
        library.deleteSubscription(sub.id)
        assertEquals(listOf("M"), library.state.value.nodes.map(Node::name))
        assertEquals(manual.single().id, library.state.value.settings.selectedNodeId)
        library.deleteNodes(setOf(manual.single().id))
        assertNull(library.state.value.settings.selectedNodeId)
    }

    @Test
    fun `a first subscription selects its first server, as adding servers by hand does`() = runBlocking {
        val library = Library(store())
        val sub = library.addSubscription("S", "https://example.com/s")
        library.refreshed(sub.id, FetchedSubscription("", null, null, null), listOf(Imported(proxy("S1")), Imported(proxy("S2"))))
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

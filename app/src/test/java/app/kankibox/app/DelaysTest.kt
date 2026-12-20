package app.kankibox.app

import app.kankibox.core.CoreApi
import app.kankibox.core.FakeCore
import app.kankibox.core.RpcClient
import app.kankibox.importer.Imported
import app.kankibox.store.Library
import app.kankibox.store.SoftwareSealer
import app.kankibox.store.StateStore
import app.kankibox.vpn.CoreController
import app.kankibox.vpn.VpnState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DelaysTest {
    @get:Rule val temp = TemporaryFolder()

    /** What the fake core answers for each `delay.run`, in order: proxy name → value (absent: no answer). */
    private class Script(vararg val runs: Map<String, Int>) {
        val asked = mutableListOf<List<String>>()
    }

    private fun delays(script: Script, servers: List<String>): Pair<Delays, Map<String, String>> = runBlocking {
        val core = FakeCore { method, id, params ->
            FakeCore.handshake(method, id)?.let { return@FakeCore it }
            when (method) {
                "config.apply" -> listOf(FakeCore.result(id, buildJsonObject { put("warnings", JsonArray(emptyList())) }))
                "delay.run" -> {
                    val proxies = params!!["proxies"]!!.jsonArray.map { it.jsonPrimitive.content }
                    script.asked += proxies
                    val answers = script.runs[script.asked.lastIndex]
                    val sub = 100L + script.asked.size
                    val events = proxies.mapNotNull { name -> answers[name]?.let { value -> resultEvent(name, value) } } + doneEvent()
                    listOf(FakeCore.result(id, buildJsonObject { put("sub", sub) }), FakeCore.event(sub, "1", events))
                }
                else -> emptyList()
            }
        }
        val home = temp.newFolder("home")
        val api = CoreApi(RpcClient(core), home.path, 34)
        val store = StateStore(File(temp.root, "state.bin"), SoftwareSealer(), Dispatchers.IO)
        val added = Library(store).addNodes(servers.map { name ->
            Imported(buildJsonObject { put("name", name); put("type", "vless"); put("server", "192.0.2.1"); put("port", 443)
                put("uuid", java.util.UUID.nameUUIDFromBytes(name.toByteArray()).toString())
            })
        })
        Delays(api, CoreController(api, home), store, MutableStateFlow(VpnState.Idle)) to added.associate { it.name to it.id }
    }

    @Test
    fun `a server that fails once is tried again and only both failures count as dead`() = runBlocking {
        val script = Script(
            mapOf("A" to 120, "B" to -1, "C" to -2),
            mapOf("B" to 300, "C" to -1),
        )
        val (delays, ids) = delays(script, listOf("A", "B", "C"))

        assertNull(withTimeout(5_000) { delays.test() })

        assertEquals(listOf(listOf("A", "B", "C"), listOf("B", "C")), script.asked)
        val shown = delays.all.value
        assertEquals(Delay.Ms(120), shown[ids["A"]])
        assertEquals(Delay.Ms(300), shown[ids["B"]])
        assertEquals(Delay.Timeout, shown[ids["C"]])
    }

    @Test
    fun `servers that all answer are not tested twice`() = runBlocking {
        val script = Script(mapOf("A" to 80, "B" to 95))
        val (delays, ids) = delays(script, listOf("A", "B"))

        delays.test(setOf(ids.getValue("B")))

        assertEquals(listOf(listOf("B")), script.asked)
        assertEquals(mapOf(ids["B"] to Delay.Ms(95)), delays.all.value)
    }

    @Test
    fun `a server the core never reported is retried and then shown as failed, not testing`() = runBlocking {
        val script = Script(mapOf("A" to 50), emptyMap())
        val (delays, ids) = delays(script, listOf("A", "B"))

        delays.test()

        assertEquals(listOf(listOf("A", "B"), listOf("B")), script.asked)
        assertEquals(Delay.Ms(50), delays.all.value[ids["A"]])
        assertEquals(Delay.Failed, delays.all.value[ids["B"]])
    }

    private fun resultEvent(name: String, value: Int): JsonObject =
        buildJsonObject { put("type", "result"); put("name", name); put("url", "https://example.com/generate_204"); put("value", value) }

    private fun doneEvent(): JsonObject = buildJsonObject { put("type", "done") }
}

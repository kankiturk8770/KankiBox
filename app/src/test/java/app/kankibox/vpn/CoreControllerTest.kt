package app.kankibox.vpn

import app.kankibox.core.CoreApi
import app.kankibox.core.FakeCore
import app.kankibox.core.RpcClient
import app.kankibox.model.Node
import app.kankibox.model.Settings
import app.kankibox.profile.RuntimeProfile
import app.kankibox.store.AppState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CoreControllerTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun `the core gets the servers, groups and rules in a file at an absolute path and every other setting in the overlay`() = runBlocking {
        val applied = mutableListOf<String>()
        val overlays = mutableListOf<JsonObject>()
        val fake = FakeCore { method, id, params ->
            FakeCore.handshake(method, id) ?: when (method) {
                "config.apply" -> {
                    applied += params!!["profile"]!!.jsonObject["path"]!!.jsonPrimitive.content
                    params["overlay"]?.jsonObject?.let(overlays::add)
                    listOf(FakeCore.result(id, buildJsonObject { putJsonArray("warnings") { } }))
                }
                else -> listOf(FakeCore.error(id, -32601, "unexpected $method"))
            }
        }
        val home = temp.newFolder("home")
        val controller = CoreController(CoreApi(RpcClient(fake), home.path, 0), home)
        val node = Node("n1", "Hy2", buildJsonObject { put("type", "hysteria2"); put("server", "203.0.113.6"); put("port", 8443); put("password", "p") })

        controller.apply(AppState(nodes = listOf(node), settings = Settings(selectedNodeId = "n1")))

        // In the app the core runs in the app's process, whose working directory is `/`, and opens the
        // path as given: a relative name was "open config.yaml: No such file or directory" on phones.
        val path = File(applied.single())
        assertTrue("absolute: $path", path.isAbsolute)
        assertEquals(File(home, CoreController.PROFILE).absoluteFile, path)
        assertTrue(path.readText().contains("203.0.113.6"))

        // Concord reads only these sections from the file (`crates/config/src/merge.rs`): the rest,
        // the delay semantics and DNS included, must come in the overlay or the core never has it.
        val file = Json.parseToJsonElement(path.readText()).jsonObject
        assertEquals(setOf("proxies", "proxy-groups", "rules"), file.keys)
        val overlay = overlays.single()
        assertTrue("unified delay in the overlay", overlay["unified-delay"]!!.jsonPrimitive.boolean)
        assertFalse(overlay["ipv6"]!!.jsonPrimitive.boolean)
        assertEquals("rule", overlay["mode"]!!.jsonPrimitive.content)
        assertTrue("DNS in the overlay", overlay["dns"]!!.jsonObject["enable"]!!.jsonPrimitive.boolean)
        assertTrue(RuntimeProfile.SECTIONS.none(overlay::containsKey))
    }
}

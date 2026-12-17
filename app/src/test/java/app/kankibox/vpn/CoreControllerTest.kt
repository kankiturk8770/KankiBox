package app.kankibox.vpn

import app.kankibox.core.CoreApi
import app.kankibox.core.FakeCore
import app.kankibox.core.RpcClient
import app.kankibox.store.AppState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CoreControllerTest {
    @get:Rule val temp = TemporaryFolder()

    /**
     * The embedded core opens `config.apply`'s path as given, against the process cwd (`/` on
     * Android), not under its home: a bare `config.yaml` failed with `os error 2`.
     */
    @Test
    fun `the applied profile path opens the profile just written, whatever the cwd`() = runBlocking {
        val home = temp.newFolder("core")
        var opened: String? = null
        val fake = FakeCore { method, id, params ->
            FakeCore.handshake(method, id) ?: when (method) {
                "config.apply" -> {
                    val path = params!!["profile"]!!.jsonObject["path"]!!.jsonPrimitive.content
                    val file = File(path)
                    if (!file.isFile) {
                        listOf(FakeCore.error(id, -32000, "open $path: No such file or directory (os error 2)"))
                    } else {
                        opened = file.readText()
                        listOf(FakeCore.result(id, buildJsonObject { put("warnings", JsonArray(emptyList())) }))
                    }
                }
                else -> listOf(FakeCore.error(id, -32601, "no method"))
            }
        }
        val controller = CoreController(CoreApi(RpcClient(fake), home.path, 34), home)

        val profile = controller.apply(AppState())

        assertNotNull(opened)
        assertEquals(profile.json.toString(), opened)
        assertEquals(opened, File(home, CoreController.PROFILE).readText())
    }
}

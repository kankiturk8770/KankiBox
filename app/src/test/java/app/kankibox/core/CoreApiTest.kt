package app.kankibox.core

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

class CoreApiTest {
    /** Like Concord, refuses every request on a session that has not had `core.hello`. */
    private fun strictCore(): FakeCore {
        lateinit var core: FakeCore
        val greeted = mutableSetOf<Int>()
        core = FakeCore { method, id, _ ->
            when (method) {
                "core.hello" -> {
                    greeted += core.opened
                    listOf(FakeCore.result(id, buildJsonObject { put("protocol", 1) }))
                }
                "\$/cancel", "\$/credit" -> emptyList()
                "traffic.watch" -> listOf(FakeCore.result(id, buildJsonObject { put("sub", 1); put("snapshot", buildJsonObject { put("up", 1) }) }))
                else -> if (core.opened in greeted) {
                    listOf(FakeCore.result(id, JsonObject(emptyMap())))
                } else {
                    listOf(FakeCore.error(id, -32002, "core.hello must be the first call on a connection"))
                }
            }
        }
        return core
    }

    @Test
    fun `a session the core closed is replaced by one that has the handshake`() = runBlocking {
        val core = strictCore()
        val api = CoreApi(RpcClient(core), "/home", 34)
        api.startEngine()
        core.receiver!!.onClosed()

        api.stopEngine()
        core.receiver!!.onClosed()
        assertEquals(1L, api.watchTraffic().first().up)

        assertEquals(3, core.opened)
        val handshake = listOf("core.hello", "core.init")
        assertEquals(handshake + "engine.start" + handshake + "engine.stop" + handshake + "traffic.watch", core.methods().filterNot { it.startsWith("$") })
    }

    @Test
    fun `the handshake runs once per session however many requests ask for it`() = runBlocking {
        val core = strictCore()
        val api = CoreApi(RpcClient(core), "/home", 34)
        repeat(3) { api.select("PROXY", "a") }
        assertEquals(1, core.methods().count { it == "core.hello" })
    }
}

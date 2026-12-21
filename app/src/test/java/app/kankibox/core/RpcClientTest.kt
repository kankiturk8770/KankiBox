package app.kankibox.core

import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RpcClientTest {
    @Test
    fun `a call returns its result and an error answer becomes a typed exception`() = runBlocking {
        val core = FakeCore { method, id, _ ->
            if (method == "ok") listOf(FakeCore.result(id, JsonPrimitive(7))) else listOf(FakeCore.error(id, -32602, "bad params"))
        }
        val rpc = RpcClient(core)
        assertEquals(JsonPrimitive(7), rpc.call("ok"))
        val error = assertThrows(CoreCallException::class.java) { runBlocking { rpc.call("broken") } }
        assertEquals(-32602, error.code)
        assertEquals("invalid", error.kind)
        assertEquals("bad params", error.message)
    }

    @Test
    fun `a call the core never answers times out and is cancelled at the core`() = runBlocking {
        val core = FakeCore { _, _, _ -> emptyList() }
        val rpc = RpcClient(core)
        val error = assertThrows(CoreCallException::class.java) { runBlocking { rpc.call("slow", timeoutMs = 50) } }
        assertEquals("timeout", error.kind)
        val cancel = core.sent.last()
        assertEquals("\$/cancel", cancel["method"]!!.jsonPrimitive.content)
        assertEquals(core.sent.first()["id"]!!.jsonPrimitive.long, cancel["params"]!!.jsonObject["id"]!!.jsonPrimitive.long)
    }

    @Test
    fun `a stream emits snapshot then events, gives credit per batch and cancels when the collector stops`() = runBlocking {
        val core = FakeCore { method, id, params ->
            when (method) {
                "traffic.watch" -> {
                    assertEquals(4L, params!!["credit"]!!.jsonPrimitive.long)
                    listOf(
                        FakeCore.result(id, buildJsonObject { put("sub", 9); put("snapshot", 0) }),
                        FakeCore.event(9, "0", listOf(JsonPrimitive(1), JsonPrimitive(2))),
                        FakeCore.event(9, "1", listOf(JsonPrimitive(3))),
                    )
                }
                else -> emptyList()
            }
        }
        val items = RpcClient(core).stream("traffic.watch").take(4).toList()
        assertEquals(listOf(0, 1, 2, 3).map(::JsonPrimitive), items)
        assertEquals(1, core.methods().count { it == "\$/credit" })
        assertEquals("\$/cancel", core.methods().last())
    }

    @Test
    fun `a delay run finishes at its done event though the core sends no end mark`() = runBlocking {
        val core = FakeCore { method, id, _ ->
            FakeCore.handshake(method, id)?.let { return@FakeCore it }
            if (method != "delay.run") return@FakeCore emptyList()
            val result = { name: String, value: Int ->
                buildJsonObject { put("type", "result"); put("name", name); put("url", "u"); put("value", value) }
            }
            listOf(
                FakeCore.result(id, buildJsonObject { put("sub", 5) }),
                FakeCore.event(5, "1", listOf(result("a", 120), result("b", -1))),
                FakeCore.event(5, "2", listOf(buildJsonObject { put("type", "done") })),
            )
        }
        val results = withTimeout(5_000) { CoreApi(RpcClient(core), "/unused", 34).delayRun(listOf("a", "b"), "u", 1000, 2).toList() }
        assertEquals(listOf(DelayResult("a", 120), DelayResult("b", -1)), results)
        assertEquals("\$/cancel", core.methods().last())
    }

    @Test
    fun `the group watch starts from the whole list and keeps it current, GLOBAL left out`() = runBlocking {
        val group = { name: String, type: String, now: String?, all: List<String> ->
            buildJsonObject {
                put("name", name); put("type", type); put("now", now); put("testUrl", ""); put("hidden", false); put("icon", ""); put("emptyFallback", "")
                put("all", JsonArray(all.map(::JsonPrimitive)))
            }
        }
        val core = FakeCore { method, id, _ ->
            FakeCore.handshake(method, id)?.let { return@FakeCore it }
            if (method != "proxy.watch") return@FakeCore emptyList()
            listOf(
                FakeCore.result(id, buildJsonObject {
                    put("sub", 3)
                    put("snapshot", buildJsonObject {
                        put("order", JsonArray(emptyList()))
                        put("groups", JsonArray(listOf(group("GLOBAL", "Selector", "Proxy", listOf("Proxy")), group("Proxy", "Selector", "A", listOf("A", "B")), group("Old", "URLTest", "A", listOf("A")))))
                        put("nodes", JsonArray(emptyList()))
                    })
                }),
                FakeCore.event(3, "1", listOf(buildJsonObject {
                    put("groups", JsonArray(listOf(group("Proxy", "Selector", "B", listOf("A", "B")))))
                    put("removed", JsonArray(listOf(JsonPrimitive("Old"))))
                })),
            )
        }
        val seen = withTimeout(5_000) { CoreApi(RpcClient(core), "/unused", 34).watchGroups().take(2).toList() }
        assertEquals(setOf("Proxy", "Old"), seen[0].keys)
        assertEquals("A", seen[0].getValue("Proxy").now)
        assertEquals("urltest", seen[0].getValue("Old").type)
        assertEquals(setOf("Proxy"), seen[1].keys)
        assertEquals("B", seen[1].getValue("Proxy").now)
        assertEquals(listOf("A", "B"), seen[1].getValue("Proxy").members)
    }

    @Test
    fun `a service check names the node and services and reads each answer`() = runBlocking {
        val core = FakeCore { method, id, params ->
            FakeCore.handshake(method, id) ?: if (method != "probe.services") {
                emptyList()
            } else {
                assertEquals("🚀 Proxy", params!!["proxy"]!!.jsonPrimitive.content)
                assertEquals(2, params["names"]!!.jsonArray.size)
                val item = { name: String, status: String, region: String ->
                    buildJsonObject { put("name", name); put("status", status); put("region", region); put("checkedAt", 1); put("epoch", 1); put("version", 1) }
                }
                listOf(FakeCore.result(id, buildJsonObject {
                    put("items", JsonArray(listOf(item("chatgpt", "available", "DE"), item("gemini", "unsupported-region", ""))))
                }))
            }
        }
        val checks = CoreApi(RpcClient(core), "/unused", 34).probeServices("🚀 Proxy", listOf("chatgpt", "gemini"), 1000)
        assertEquals(listOf(ServiceCheck("chatgpt", "available", "DE"), ServiceCheck("gemini", "unsupported-region", "")), checks)
    }

    @Test
    fun `a resync event fails the stream with StreamResyncException`() {
        val core = FakeCore { method, id, _ ->
            if (method != "log.watch") return@FakeCore emptyList()
            listOf(
                FakeCore.result(id, buildJsonObject { put("sub", 3) }),
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("method", "\$/event")
                    put("params", buildJsonObject { put("sub", 3); put("seq", 0); put("resync", true) })
                },
            )
        }
        assertThrows(StreamResyncException::class.java) { runBlocking { RpcClient(core).stream("log.watch").toList() } }
    }

    @Test
    fun `when the core closes the session pending calls fail and the next call opens a new one`() = runBlocking {
        lateinit var core: FakeCore
        var closeNext = true
        core = FakeCore { _, id, _ ->
            if (closeNext) {
                closeNext = false
                core.receiver!!.onClosed()
                emptyList()
            } else {
                listOf(FakeCore.result(id, JsonObject(emptyMap())))
            }
        }
        val rpc = RpcClient(core)
        assertThrows(CoreUnavailableException::class.java) { runBlocking { rpc.call("first") } }
        rpc.call("second")
        assertEquals(2, core.opened)
    }

    @Test
    fun `a frame that is not JSON is dropped without breaking the session`() = runBlocking {
        val core = FakeCore { _, id, _ -> listOf(FakeCore.result(id, JsonPrimitive("fine"))) }
        val rpc = RpcClient(core)
        rpc.call("warm")
        assertTrue(core.receiver!!.onFrame("not json".encodeToByteArray()))
        assertEquals(JsonPrimitive("fine"), rpc.call("again"))
    }

    /** A core whose `geo.update` only starts the download and reports [phases] for [name] on `events.watch`, as Concord does. */
    private fun geoCore(name: String, vararg phases: Pair<String, String>) = FakeCore { method, id, _ ->
        FakeCore.handshake(method, id)?.let { return@FakeCore it }
        when (method) {
            "events.watch" -> listOf(FakeCore.result(id, buildJsonObject { put("sub", 4) }))
            "geo.update" -> listOf(FakeCore.result(id, JsonObject(emptyMap()))) + phases.mapIndexed { index, (phase, error) ->
                FakeCore.event(4, "$index", listOf(
                    buildJsonObject { put("type", "resourceUpdate"); put("kind", "geo"); put("name", "ASN"); put("phase", "updated") },
                    buildJsonObject { put("type", "resourceUpdate"); put("kind", "geo"); put("name", name); put("phase", phase); put("error", error) },
                ))
            }
            else -> emptyList()
        }
    }

    @Test
    fun `a geo update returns only after the database's final phase, with the watch opened before the download`() = runBlocking {
        val core = geoCore("MMDB", "updating" to "", "updated" to "")
        withTimeout(5_000) { CoreApi(RpcClient(core), "/unused", 34).updateGeo("MMDB") }
        val methods = core.methods().filter { it == "events.watch" || it == "geo.update" }
        assertEquals(listOf("events.watch", "geo.update"), methods)
    }

    @Test
    fun `a geo update whose download fails throws the core's reason, not success`() {
        val core = geoCore("MMDB", "updating" to "", "failed" to "fetch: connection refused")
        val error = assertThrows(CoreCallException::class.java) {
            runBlocking { withTimeout(5_000) { CoreApi(RpcClient(core), "/unused", 34).updateGeo("MMDB") } }
        }
        assertTrue(error.message, error.message.contains("connection refused"))
    }

    @Test
    fun `an unchanged geo database counts as updated`() = runBlocking {
        withTimeout(5_000) { CoreApi(RpcClient(geoCore("GEOSITE", "unchanged" to "")), "/unused", 34).updateGeo("GEOSITE") }
    }

    @Test
    fun `a geo update already running is waited for instead of failing`() = runBlocking {
        val core = FakeCore { method, id, _ ->
            FakeCore.handshake(method, id)?.let { return@FakeCore it }
            when (method) {
                "events.watch" -> listOf(FakeCore.result(id, buildJsonObject { put("sub", 6) }))
                "geo.update" -> listOf(
                    buildJsonObject {
                        put("jsonrpc", "2.0"); put("id", id)
                        put("error", buildJsonObject {
                            put("code", -32000); put("message", "geo update already in progress: MMDB")
                            put("data", buildJsonObject { put("kind", "conflict"); put("state", "updating") })
                        })
                    },
                    FakeCore.event(6, "0", listOf(buildJsonObject { put("type", "resourceUpdate"); put("kind", "geo"); put("name", "MMDB"); put("phase", "updated") })),
                )
                else -> emptyList()
            }
        }
        withTimeout(5_000) { CoreApi(RpcClient(core), "/unused", 34).updateGeo("MMDB") }
    }
}

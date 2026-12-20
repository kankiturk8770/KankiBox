package app.kankibox.importer

import app.kankibox.Samples
import app.kankibox.core.CoreApi
import app.kankibox.core.FakeCore
import app.kankibox.core.RpcClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ImporterTest {
    @get:Rule val temp = TemporaryFolder()

    /** A profile as `config.read` gives it: one server, no groups. */
    private val plainProfile = buildJsonObject {
        put("proxies", buildJsonArray { add(buildJsonObject { put("name", "Y"); put("type", "trojan"); put("server", "203.0.113.7"); put("port", 443) }) })
        put("proxy-groups", JsonArray(emptyList()))
        put("rule", JsonArray(emptyList()))
    }

    /**
     * A core that decodes VLESS and Hysteria2 links the way Concord answers `convert.decodeLinks`,
     * and reads a Clash profile as `config.read` does, answering [config].
     */
    private fun core(home: File, config: JsonObject = plainProfile, onProfile: (File) -> Unit = {}): Pair<FakeCore, Importer> {
        val fake = FakeCore { method, id, params ->
            FakeCore.handshake(method, id) ?: when (method) {
                "convert.decodeLinks" -> listOf(
                    FakeCore.result(id, buildJsonObject {
                        put("results", buildJsonArray {
                            params!!["lines"]!!.jsonArray.forEach { line ->
                                val text = line.jsonPrimitive.content
                                add(
                                    when {
                                        text.startsWith("vless://") -> buildJsonArray {
                                            add(buildJsonObject {
                                                put("name", "Vision"); put("type", "vless"); put("server", "203.0.113.5"); put("port", 443)
                                                putJsonObject("reality-opts") { put("public-key", "k") }
                                            })
                                        }
                                        text.startsWith("hysteria2://") -> buildJsonArray {
                                            add(buildJsonObject { put("name", "HY2"); put("type", "hysteria2"); put("server", "203.0.113.6"); put("port", 8443) })
                                        }
                                        else -> JsonArray(emptyList())
                                    },
                                )
                            }
                        })
                    }),
                )
                "config.read" -> {
                    val path = params!!["profile"]!!.jsonObject["path"]!!.jsonPrimitive.content
                    onProfile(File(home, path))
                    listOf(FakeCore.result(id, buildJsonObject { put("config", config) }))
                }
                else -> listOf(FakeCore.error(id, -32601, "no method"))
            }
        }
        return fake to Importer(CoreApi(RpcClient(fake), home.path, 34), home)
    }

    @Test
    fun `mixed links go to the core except masque, every proxy is hardened and keeps its link`() = runBlocking {
        val (fake, importer) = core(temp.root)
        val result = importer.import("${Samples.VLESS_LINK}\n${Samples.MASQUE_H2}\n\n${Samples.HY2_LINK}\nunknown://x")
        assertEquals(listOf("Warp H2", "Vision", "HY2"), result.proxies.map { it.proxy["name"]!!.jsonPrimitive.content })
        assertEquals(Samples.VLESS_LINK, result.proxies[1].link)
        val reality = result.proxies[1].proxy["reality-opts"]!!.jsonObject
        assertTrue(reality["support-x25519mlkem768"]!!.jsonPrimitive.boolean)
        assertEquals(listOf("Unsupported link: unknown://…"), result.skipped)
        val decoded = fake.sent.first { it["method"]!!.jsonPrimitive.content == "convert.decodeLinks" }
        assertEquals(3, decoded["params"]!!.jsonObject["lines"]!!.jsonArray.size)
    }

    @Test
    fun `a base64 subscription body is decoded before reading its links`() = runBlocking {
        val (_, importer) = core(temp.root)
        val body = java.util.Base64.getEncoder().encodeToString("${Samples.VLESS_LINK}\n${Samples.HY2_LINK}".toByteArray())
        assertEquals(2, importer.import(body).proxies.size)
    }

    @Test
    fun `a clash profile is read by the core from a file inside home that is removed afterwards`() = runBlocking {
        var seen: File? = null
        val (fake, importer) = core(temp.root) { file -> seen = file; assertTrue(file.readText().startsWith("proxies:")) }
        val result = importer.import("proxies:\n  - {name: Y, type: trojan, server: 203.0.113.7, port: 443, password: p}\n")
        assertEquals("Y", result.proxies.single().proxy["name"]!!.jsonPrimitive.content)
        assertNull("no groups: only the servers are kept", result.profile)
        assertTrue(seen!!.canonicalPath.startsWith(temp.root.canonicalPath))
        assertTrue(!seen!!.exists())
        // The core's link reader cannot read YAML: the profile reader must be the one asked.
        assertTrue("config.read" in fake.methods())
        assertTrue("convert.subscription" !in fake.methods())
    }

    @Test
    fun `a clash profile with groups keeps them, its rules and only safe providers, and its names as written`() = runBlocking {
        val long = "HK  01 | " + "x".repeat(Hardening.MAX_NAME)
        val config = buildJsonObject {
            put("proxies", buildJsonArray {
                add(buildJsonObject { put("name", long); put("type", "trojan"); put("server", "203.0.113.7"); put("port", 443) })
                add(buildJsonObject { put("name", "JP"); put("type", "ss"); put("server", "203.0.113.8"); put("port", 8388); put("dialer-proxy", long) })
            })
            put("proxy-groups", buildJsonArray {
                add(buildJsonObject { put("name", "Proxy"); put("type", "select"); put("proxies", buildJsonArray { add("Auto"); add(long); add("JP") }) })
                add(buildJsonObject { put("name", "Auto"); put("type", "url-test"); put("proxies", buildJsonArray { add(long); add("JP") }) })
                add(buildJsonObject { put("name", "Chain"); put("type", "relay"); put("proxies", buildJsonArray { add(long); add("JP") }) })
            })
            put("rules", buildJsonArray { add("RULE-SET,ads,REJECT"); add("GEOIP,IR,DIRECT"); add("MATCH,Proxy") })
            putJsonObject("rule-providers") {
                putJsonObject("ads") { put("type", "http"); put("behavior", "domain"); put("url", "https://example.com/ads.yaml"); put("path", "../../outside.yaml") }
                putJsonObject("plain") { put("type", "http"); put("behavior", "domain"); put("url", "http://example.com/x.yaml") }
                putJsonObject("disk") { put("type", "file"); put("behavior", "domain"); put("path", "/sdcard/rules.yaml") }
            }
            put("dns", buildJsonObject { put("enable", true) })
        }
        val (_, importer) = core(temp.root, config)
        val result = importer.import("proxies:\n  - {name: a}\nproxy-groups:\n  - {name: Proxy}\n")
        assertEquals(listOf(long, "JP"), result.proxies.map { it.proxy["name"]!!.jsonPrimitive.content })
        val profile = result.profile!!
        assertEquals(listOf("Proxy", "Auto"), profile.groupNames)
        assertEquals(listOf("RULE-SET,ads,REJECT", "GEOIP,IR,DIRECT", "MATCH,Proxy"), profile.rules)
        assertEquals(setOf("ads"), profile.ruleProviders.keys)
        assertNull("the core keeps downloads in its own place", profile.ruleProviders.getValue("ads")["path"])
        assertEquals("two providers and the relay group", 3, result.skipped.size)
        // Hardening still runs on profile servers.
        assertEquals("true", result.proxies[1].proxy["udp"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a profile with no servers of its own is refused with a reason`() {
        val config = buildJsonObject {
            put("proxies", JsonArray(emptyList()))
            put("proxy-groups", buildJsonArray { add(buildJsonObject { put("name", "P"); put("type", "select"); put("use", buildJsonArray { add("sub") }) }) })
            putJsonObject("proxy-providers") { putJsonObject("sub") { put("type", "http"); put("url", "https://example.com/sub") } }
        }
        val (_, importer) = core(temp.root, config)
        val error = assertThrows(ImportException::class.java) { runBlocking { importer.import("proxy-providers:\n  sub: {}\n") } }
        assertTrue(error.message!!.contains("only providers"))
    }

    @Test
    fun `wireguard and xray files are read without the core`() = runBlocking {
        val (fake, importer) = core(temp.root)
        assertEquals("wireguard", importer.import(Samples.AMNEZIA_CONF).proxies.single().proxy["type"]!!.jsonPrimitive.content)
        assertEquals("vless", importer.import(Samples.XRAY_REALITY_XHTTP).proxies.single().proxy["type"]!!.jsonPrimitive.content)
        assertTrue(fake.methods().none { it.startsWith("convert.") })
    }

    @Test
    fun `nothing importable and oversized input are readable errors`() {
        val (_, importer) = core(temp.root)
        val nothing = assertThrows(ImportException::class.java) { runBlocking { importer.import("hello there") } }
        assertTrue(nothing.message!!.startsWith("Nothing could be imported"))
        assertThrows(ImportException::class.java) { runBlocking { importer.import("a".repeat(ShareText.MAX_BYTES + 1)) } }
        assertThrows(ImportException::class.java) { runBlocking { importer.import("  \u200b ") } }
    }
}

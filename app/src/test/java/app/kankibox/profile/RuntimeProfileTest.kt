package app.kankibox.profile

import app.kankibox.Samples
import app.kankibox.importer.Hardening
import app.kankibox.importer.MasqueLink
import app.kankibox.importer.WireGuardConf
import app.kankibox.importer.WireGuardLink
import app.kankibox.importer.XrayJson
import app.kankibox.model.DnsMode
import app.kankibox.model.Node
import app.kankibox.model.RoutingMode
import app.kankibox.model.Settings
import app.kankibox.store.AppState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The profiles built here are also written to `app/build/test-profiles/`, where
 * `scripts/check-profiles.sh` has the real core validate them.
 */
class RuntimeProfileTest {
    private val nodes = listOf(
        Node("vless", "Sweden", Hardening.apply(XrayJson.parse(Samples.XRAY_REALITY_XHTTP).first.single())),
        Node("awg", "Turkey", Hardening.apply(WireGuardConf.parse(Samples.AMNEZIA_CONF, "Turkey"))),
        Node("masque", "Warp", Hardening.apply(MasqueLink.parse(Samples.MASQUE_H2))),
        Node("hy2", "Sweden", Hardening.apply(buildJsonObject {
            put("type", "hysteria2"); put("server", "203.0.113.6"); put("port", 8443); put("password", "secret"); put("sni", "www.example.com")
        })),
        Node("wg", "Warp link", Hardening.apply(WireGuardLink.parse(Samples.WIREGUARD_LINK))),
        // Saved by an older version, before hardening dropped the empty ALPN VMess links carry.
        Node("vmess", "VMess", buildJsonObject {
            put("type", "vmess"); put("server", "203.0.113.10"); put("port", "443"); put("uuid", Samples.UUID); put("alterId", "0")
            put("cipher", "auto"); put("tls", true); put("network", "ws"); put("alpn", JsonArray(listOf(JsonPrimitive(""))))
            putJsonObject("ws-opts") { put("path", "/vm") }
        }),
        Node("trojan", "Trojan WS", Hardening.apply(buildJsonObject {
            put("type", "trojan"); put("server", "203.0.113.8"); put("port", 443); put("password", "p"); put("network", "ws")
            putJsonObject("ws-opts") { put("path", "/ws") }
        })),
    )

    private fun write(name: String, profile: RuntimeProfile) = write(name, profile.json)

    private fun write(name: String, json: JsonObject) {
        val dir = File("build/test-profiles").apply { mkdirs() }
        File(dir, "$name.yaml").writeText(json.toString())
    }

    private fun rules(profile: RuntimeProfile) = profile.json["rules"]!!.jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun `default profile routes Iran direct, private ranges direct and the rest through PROXY`() {
        val profile = RuntimeProfile.build(Settings(selectedNodeId = "awg"), nodes, GeoFiles(geoip = false, geosite = false))
        write("default", profile)
        val rules = rules(profile)
        assertEquals("MATCH,PROXY", rules.last())
        assertTrue("DOMAIN-SUFFIX,ir,DIRECT" in rules)
        assertTrue(rules.none { it.startsWith("GEOIP") || it.startsWith("GEOSITE") })
        assertTrue("IP-CIDR,10.0.0.0/8,DIRECT,no-resolve" in rules)
        assertEquals(mapOf("PROXY" to "Turkey"), profile.selection(AppState(settings = Settings(selectedNodeId = "awg"))))
        val dns = profile.json["dns"]!!.jsonObject
        assertEquals("fake-ip", dns["enhanced-mode"]!!.jsonPrimitive.content)
        assertTrue(dns["nameserver-policy"]!!.jsonObject.containsKey("+.ir"))
        assertNull(profile.json["mixed-port"])
    }

    @Test
    fun `Iranian names are resolved by the direct servers, dialed directly`() {
        val settings = Settings(directDns = listOf("192.0.2.53", "tls://dns.example.com", "https://dns.example.com/dns-query#PROXY"))
        val profile = RuntimeProfile.build(settings, nodes, GeoFiles(geoip = false, geosite = false))
        write("iran-dns", profile)
        val dns = profile.json["dns"]!!.jsonObject
        val iran = dns["nameserver-policy"]!!.jsonObject["+.ir"]!!.jsonArray.map { it.jsonPrimitive.content }
        // Without `#DIRECT` respect-rules would send these queries through the proxy server.
        assertEquals(listOf("192.0.2.53#DIRECT", "tls://dns.example.com#DIRECT", "https://dns.example.com/dns-query#PROXY"), iran)
        assertEquals(JsonPrimitive(true), dns["respect-rules"])
    }

    @Test
    fun `duplicate names get a suffix and reserved group names are never taken`() {
        val withReserved = nodes + Node("x", "PROXY", buildJsonObject { put("type", "socks5"); put("server", "203.0.113.9"); put("port", 1080) })
        val profile = RuntimeProfile.build(Settings(), withReserved, GeoFiles(false, false))
        assertEquals("Sweden", profile.nameOf["vless"])
        assertEquals("Sweden (2)", profile.nameOf["hy2"])
        assertEquals("PROXY (2)", profile.nameOf["x"])
        val names = profile.json["proxies"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertEquals(names.size, names.toSet().size)
        write("names", profile)
    }

    @Test
    fun `geo rules, ad block, custom rules, local proxy and real-ip DNS appear only when asked`() {
        val settings = Settings(
            blockAds = true, customRules = listOf("DOMAIN-SUFFIX,example.org,DIRECT"), dnsMode = DnsMode.REAL_IP,
            localProxy = true, allowLan = true, localProxyPort = 10809, autoSelect = true, routing = RoutingMode.GLOBAL,
        )
        val profile = RuntimeProfile.build(settings, nodes, GeoFiles(geoip = true, geosite = true))
        val rules = rules(profile)
        assertEquals("GEOSITE,category-ads-all,REJECT", rules.first())
        assertEquals("DOMAIN-SUFFIX,example.org,DIRECT", rules[1])
        assertTrue("GEOIP,IR,DIRECT" in rules)
        assertEquals(10809, profile.json["mixed-port"]!!.jsonPrimitive.content.toInt())
        assertEquals("*", profile.json["bind-address"]!!.jsonPrimitive.content)
        assertEquals("redir-host", profile.json["dns"]!!.jsonObject["enhanced-mode"]!!.jsonPrimitive.content)
        assertEquals("global", profile.json["mode"]!!.jsonPrimitive.content)
        assertEquals(mapOf("PROXY" to "AUTO"), profile.selection(AppState(settings = settings)))
        // The check script runs without geo databases, so its copy drops the geo rules only.
        val rulesWithoutGeo = JsonArray(profile.json["rules"]!!.jsonArray.filterNot { it.jsonPrimitive.content.startsWith("GEO") })
        write("everything", JsonObject(profile.json + ("rules" to rulesWithoutGeo)))
    }

    @Test
    fun `every proxy the core runs is hardened, also ones saved before a rule existed`() {
        val profile = RuntimeProfile.build(Settings(), nodes, GeoFiles(false, false))
        val vmess = profile.json["proxies"]!!.jsonArray.map { it.jsonObject }.single { it["type"]!!.jsonPrimitive.content == "vmess" }
        assertNull(vmess["alpn"])
        assertEquals("VMess", vmess["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun `an empty server list still builds a profile that routes direct`() {
        val profile = RuntimeProfile.build(Settings(), emptyList(), GeoFiles(false, false))
        assertEquals(listOf("DIRECT"), members(profile, "PROXY"))
        assertFalse(profile.selection(AppState()).isNotEmpty())
        write("empty", profile)
    }

    @Test
    fun `global mode goes through PROXY, never the core's own GLOBAL that starts on DIRECT`() {
        val settings = Settings(routing = RoutingMode.GLOBAL, selectedNodeId = "awg")
        val profile = RuntimeProfile.build(settings, nodes, GeoFiles(false, false))
        assertEquals(listOf("PROXY"), members(profile, "GLOBAL"))
        val dns = profile.json["dns"]!!.jsonObject
        // Remote DNS is reached through the tunnel as well, not dialed directly where DoH is blocked.
        assertTrue(dns["respect-rules"]!!.jsonPrimitive.boolean)
        assertEquals(settings.remoteDns, dns["nameserver"]!!.jsonArray.map { it.jsonPrimitive.content })
        write("global", profile)
    }

    @Test
    fun `direct mode resolves with the direct servers`() {
        val settings = Settings(routing = RoutingMode.DIRECT)
        val dns = RuntimeProfile.build(settings, nodes, GeoFiles(false, false)).json["dns"]!!.jsonObject
        assertFalse(dns["respect-rules"]!!.jsonPrimitive.boolean)
        assertEquals(settings.directDns, dns["nameserver"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun `with nothing selected the core runs the first server, as the app shows it`() {
        val profile = RuntimeProfile.build(Settings(), nodes, GeoFiles(false, false))
        assertEquals(mapOf("PROXY" to "Sweden"), profile.selection(AppState()))
        assertEquals(mapOf("PROXY" to "Sweden"), profile.selection(AppState(settings = Settings(selectedNodeId = "deleted"))))
        assertEquals("Turkey", profile.target("awg", auto = false))
        assertEquals("AUTO", profile.target(null, auto = true))
    }

    private fun members(profile: RuntimeProfile, group: String) = profile.json["proxy-groups"]!!.jsonArray.map { it.jsonObject }
        .single { it["name"]!!.jsonPrimitive.content == group }["proxies"]!!.jsonArray.map { it.jsonPrimitive.content }
}

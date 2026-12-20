package app.kankibox.profile

import app.kankibox.Samples
import app.kankibox.importer.Hardening
import app.kankibox.importer.WireGuardConf
import app.kankibox.model.ClashProfile
import app.kankibox.model.CoreOptions
import app.kankibox.model.FakeIpFilterMode
import app.kankibox.model.Node
import app.kankibox.model.Settings
import app.kankibox.model.Subscription
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The core options as the profile carries them; also written for `scripts/check-profiles.sh`. */
class CoreOptionsTest {
    private val nodes = listOf(Node("awg", "Turkey", Hardening.apply(WireGuardConf.parse(Samples.AMNEZIA_CONF, "Turkey"))))
    private val geo = GeoFiles(geoip = true, geosite = false)

    private fun JsonObject.obj(key: String) = getValue(key).jsonObject
    private fun JsonObject.strings(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun `untouched options build the profile KankiBox always built`() {
        val json = RuntimeProfile.build(Settings(selectedNodeId = "awg"), nodes, geo).json
        assertEquals(JsonPrimitive(true), json["unified-delay"])
        assertEquals(JsonPrimitive(true), json["tcp-concurrent"])
        for (key in listOf("keep-alive-interval", "keep-alive-idle", "disable-keep-alive", "global-ua", "hosts", "ntp", "geox-url", "geo-auto-update", "profile")) {
            assertNull(key, json[key])
        }
        val dns = json.obj("dns")
        for (key in listOf("fake-ip-range", "fake-ip-filter-mode", "use-hosts", "use-system-hosts", "prefer-h3", "cache-algorithm", "fallback", "fallback-filter")) {
            assertNull(key, dns[key])
        }
        assertEquals(listOf("+.ir"), dns.obj("nameserver-policy").keys.toList())
        val sniff = json.obj("sniffer").obj("sniff")
        assertEquals(buildJsonArray { add(JsonPrimitive(80)); add(JsonPrimitive("8080-8880")) }, sniff.obj("HTTP")["ports"])
        assertEquals(buildJsonArray { add(JsonPrimitive(443)); add(JsonPrimitive(8443)) }, sniff.obj("QUIC")["ports"])
    }

    @Test
    fun `every option reaches the profile under the core's own key`() {
        val core = CoreOptions(
            unifiedDelay = false, tcpConcurrent = false, keepAliveIntervalS = 15, keepAliveIdleS = 30, globalUa = "kankibox-test",
            fakeIpRange = "198.19.0.1/16", fakeIpFilter = listOf("+.example.com"), useHosts = false, useSystemHosts = false, preferH3 = true,
            cacheAlgorithm = "arc", hosts = listOf("router.example.com=192.0.2.1", "dual.example.com=192.0.2.2, 192.0.2.3", "broken line"),
            nameserverPolicy = listOf("+.example.com=1.1.1.1, tls://dns.example.com", "+.ir=9.9.9.9"),
            fallbackDns = listOf("https://dns.example.com/dns-query"), fallbackIpcidr = listOf("240.0.0.0/4"), fallbackDomain = listOf("+.example.org"),
            overrideDestination = false, forceDnsMapping = false, parsePureIp = false, sniffHttpPorts = listOf("80"), sniffTlsPorts = emptyList(),
            sniffForceDomains = listOf("+.example.com"), sniffSkipDomains = listOf("+.example.net"),
            ntp = true, ntpServer = "time.example.com", ntpPort = 1123, ntpIntervalMin = 60,
            geoMmdbUrl = "https://example.com/geoip.metadb", geoSiteUrl = "https://example.com/geosite.dat", geoAutoUpdate = true, geoUpdateHours = 48,
            storeFakeIp = true,
        )
        val json = RuntimeProfile.build(Settings(selectedNodeId = "awg", core = core), nodes, geo).json
        File(File("build/test-profiles").apply { mkdirs() }, "core-options.yaml").writeText(json.toString())

        assertEquals(JsonPrimitive(false), json["unified-delay"])
        assertEquals(JsonPrimitive(false), json["tcp-concurrent"])
        assertEquals(JsonPrimitive(15), json["keep-alive-interval"])
        assertEquals(JsonPrimitive(30), json["keep-alive-idle"])
        assertEquals("kankibox-test", json["global-ua"]!!.jsonPrimitive.content)
        // A line without both sides is not an entry.
        assertEquals(setOf("router.example.com", "dual.example.com"), json.obj("hosts").keys)
        assertEquals(JsonArray(listOf(JsonPrimitive("192.0.2.2"), JsonPrimitive("192.0.2.3"))), json.obj("hosts")["dual.example.com"])
        assertEquals("time.example.com", json.obj("ntp")["server"]!!.jsonPrimitive.content)
        assertEquals(JsonPrimitive(false), json.obj("ntp")["write-to-system"])
        assertEquals(setOf("mmdb", "geosite"), json.obj("geox-url").keys)
        assertEquals(JsonPrimitive(48), json["geo-update-interval"])
        assertEquals(JsonPrimitive(true), json.obj("profile")["store-fake-ip"])

        val dns = json.obj("dns")
        assertEquals("198.19.0.1/16", dns["fake-ip-range"]!!.jsonPrimitive.content)
        assertTrue("KankiBox's own filter stays, the user's is added", dns.strings("fake-ip-filter").containsAll(listOf("+.example.com", "+.lan")))
        assertEquals(JsonPrimitive(false), dns["use-hosts"])
        assertEquals("arc", dns["cache-algorithm"]!!.jsonPrimitive.content)
        // The user's entry for a pattern wins over KankiBox's own.
        assertEquals(listOf("9.9.9.9"), dns.obj("nameserver-policy").strings("+.ir"))
        assertEquals(listOf("1.1.1.1", "tls://dns.example.com"), dns.obj("nameserver-policy").strings("+.example.com"))
        assertEquals(listOf("https://dns.example.com/dns-query"), dns.strings("fallback"))
        assertEquals("IR", dns.obj("fallback-filter")["geoip-code"]!!.jsonPrimitive.content)

        val sniffer = json.obj("sniffer")
        assertEquals(JsonPrimitive(false), sniffer["override-destination"])
        assertEquals(setOf("HTTP", "QUIC"), sniffer.obj("sniff").keys)
        assertEquals(listOf("+.example.net"), sniffer.strings("skip-domain"))
    }

    @Test
    fun `a fake-IP whitelist holds only the user's domains, and fallback GeoIP needs the database`() {
        val core = CoreOptions(fakeIpFilterMode = FakeIpFilterMode.WHITELIST, fakeIpFilter = listOf("+.example.com"), fallbackDns = listOf("1.1.1.1"))
        val json = RuntimeProfile.build(Settings(core = core), nodes, GeoFiles(geoip = false, geosite = false)).json
        val dns = json.obj("dns")
        assertEquals("whitelist", dns["fake-ip-filter-mode"]!!.jsonPrimitive.content)
        assertEquals(listOf("+.example.com"), dns.strings("fake-ip-filter"))
        assertEquals(JsonPrimitive(false), dns.obj("fallback-filter")["geoip"])
        assertNull(dns.obj("fallback-filter")["geoip-code"])
    }

    @Test
    fun `the override merges over both profile shapes and never reaches what KankiBox owns`() {
        val override = CoreOverride.parse(
            """{"find-process-mode": "off", "dns": {"nameserver": ["https://dns.example.com/dns-query"], "fake-ip-ttl": 5}, "experimental": {"quic-go-disable-gso": true}}""",
        )
        val settings = Settings(selectedNodeId = "awg", core = CoreOptions(override = override))
        val own = RuntimeProfile.build(settings, nodes, geo).json
        assertEquals("off", own["find-process-mode"]!!.jsonPrimitive.content)
        assertEquals(listOf("https://dns.example.com/dns-query"), own.obj("dns").strings("nameserver"))
        assertEquals(JsonPrimitive(5), own.obj("dns")["fake-ip-ttl"])
        // Merged key by key: what the override does not name stays as KankiBox built it.
        assertEquals(JsonPrimitive(true), own.obj("dns")["enable"])
        assertTrue(own.obj("dns").containsKey("nameserver-policy"))
        File(File("build/test-profiles").apply { mkdirs() }, "core-override.yaml").writeText(own.json())

        val profile = ClashProfile(
            groups = listOf(buildJsonObject { put("name", "Proxy"); put("type", "select"); putJsonArray("proxies") { add(JsonPrimitive("Turkey")) } }),
            rules = listOf("MATCH,Proxy"),
        )
        val subscription = Subscription("s", "S", "https://example.com/s", profile = profile)
        val clash = RuntimeProfile.build(settings, nodes.map { it.copy(group = "s") }, geo, subscription).json
        assertEquals("off", clash["find-process-mode"]!!.jsonPrimitive.content)

        for (refused in listOf("""{"tun": {"enable": false}}""", """{"dns": {"enable": false}}""", """{"mixed-port": 7890}""", """{"rules": []}""", """{"routing-mark": 1}""")) {
            val error = assertThrows(OverrideException::class.java) { CoreOverride.parse(refused) }
            assertTrue(refused, error.message!!.startsWith("Set by KankiBox"))
        }
        assertThrows(OverrideException::class.java) { CoreOverride.parse("""["not", "an", "object"]""") }
        assertThrows(OverrideException::class.java) { CoreOverride.parse("""{"dns": """) }
        assertEquals(JsonObject(emptyMap()), CoreOverride.parse("  "))
        // Even an override saved some other way cannot move what KankiBox owns.
        val forced = CoreOverride.merge(own, buildJsonObject { putJsonObject("tun") { put("enable", false) }; putJsonObject("dns") { put("enable", false) } })
        assertEquals(own["tun"], forced["tun"])
        assertEquals(JsonPrimitive(true), forced.obj("dns")["enable"])
        assertFalse(CoreOverride.text(override).isBlank())
    }

    private fun JsonObject.json() = toString()
}

package app.kankibox.importer

import app.kankibox.Samples
import app.kankibox.model.Node
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class ParsersTest {
    private fun JsonObject.str(key: String) = get(key)?.jsonPrimitive?.content

    @Test
    fun `AmneziaWG conf keeps every obfuscation field with numbers as numbers and I1 verbatim`() {
        val proxy = WireGuardConf.parse(Samples.AMNEZIA_CONF, "AWG")
        assertEquals("wireguard", proxy.str("type"))
        assertEquals("192.0.2.10", proxy.str("server"))
        assertEquals(51820L, proxy["port"]!!.jsonPrimitive.long)
        assertEquals("10.8.0.2", proxy.str("ip"))
        assertEquals("fd00::2", proxy.str("ipv6"))
        assertEquals(Samples.PRESHARED, proxy.str("pre-shared-key"))
        assertEquals(1280L, proxy["mtu"]!!.jsonPrimitive.long)
        val awg = proxy["amnezia-wg-option"]!!.jsonObject
        assertEquals(4L, awg["jc"]!!.jsonPrimitive.long)
        assertEquals(70L, awg["jmax"]!!.jsonPrimitive.long)
        assertTrue(awg["h1"]!!.jsonPrimitive.isString)
        assertTrue(awg.str("i1")!!.startsWith("<b 0xc2"))
        assertTrue(awg.str("i1")!!.endsWith(">"))
        assertEquals("AWG", Node("n", "AWG", proxy).let { if (it.proxy["amnezia-wg-option"] != null) "AWG" else "WG" })
    }

    @Test
    fun `WireGuard conf errors name the missing part`() {
        val noPeer = Samples.AMNEZIA_CONF.substringBefore("[Peer]")
        assertEquals("WireGuard file has no [Peer] section", assertThrows(ImportException::class.java) { WireGuardConf.parse(noPeer, "x") }.message)
        val twoPeers = Samples.AMNEZIA_CONF + "\n[Peer]\nPublicKey = ${Samples.PUBLIC_KEY}\nEndpoint = 192.0.2.11:51820"
        assertThrows(ImportException::class.java) { WireGuardConf.parse(twoPeers, "x") }
        val badReserved = Samples.AMNEZIA_CONF.replace("PersistentKeepalive = 25", "Reserved = 1,2,300")
        assertThrows(ImportException::class.java) { WireGuardConf.parse(badReserved, "x") }
    }

    @Test
    fun `masque link keeps the plus and slash of base64 keys and reads h2`() {
        val proxy = MasqueLink.parse(Samples.MASQUE_H2)
        assertEquals("masque", proxy.str("type"))
        assertEquals("h2", proxy.str("network"))
        assertEquals(Samples.PRIVATE_KEY, proxy.str("private-key"))
        assertEquals(Samples.PUBLIC_KEY, proxy.str("public-key"))
        assertEquals("172.16.0.2", proxy.str("ip"))
        assertEquals("2606:4700:110::2", proxy.str("ipv6"))
        assertEquals("consumer-masque.example.com", proxy.str("sni"))
        assertEquals("Warp H2", proxy.str("name"))
    }

    @Test
    fun `masque link rejects an unknown alpn and a missing key`() {
        assertThrows(ImportException::class.java) { MasqueLink.parse(Samples.MASQUE_H2.replace("alpn=h2", "alpn=h1")) }
        assertThrows(ImportException::class.java) { MasqueLink.parse(Samples.MASQUE_H2.replace(Regex("publickey=[^&]+&"), "")) }
    }

    @Test
    fun `xray json takes the proxy outbound with reality and xhttp and skips freedom and blackhole`() {
        val (proxies, skipped) = XrayJson.parse(Samples.XRAY_REALITY_XHTTP)
        assertTrue(skipped.isEmpty())
        val proxy = proxies.single()
        assertEquals("vless", proxy.str("type"))
        assertEquals("Sweden XHTTP", proxy.str("name"))
        assertEquals("xhttp", proxy.str("network"))
        assertEquals("www.example.com", proxy.str("servername"))
        val reality = proxy["reality-opts"]!!.jsonObject
        assertEquals("a1b2c3", reality.str("short-id"))
        assertEquals("/x", proxy["xhttp-opts"]!!.jsonObject.str("path"))
    }

    @Test
    fun `malformed xray json is a readable error`() {
        val error = assertThrows(ImportException::class.java) { XrayJson.parse("{\"outbounds\": [") }
        assertTrue(error.message!!.startsWith("JSON is malformed"))
    }

    @Test
    fun `hardening always turns on ML-KEM for REALITY and adds a fingerprint`() {
        val proxy = buildJsonObject {
            put("type", "vless")
            put("server", "203.0.113.5")
            putJsonObject("reality-opts") { put("public-key", "k"); put("support-x25519mlkem768", false) }
        }
        val hardened = Hardening.apply(proxy)
        assertTrue(hardened["reality-opts"]!!.jsonObject["support-x25519mlkem768"]!!.jsonPrimitive.boolean)
        assertEquals("chrome", hardened.str("client-fingerprint"))
        assertTrue(hardened["udp"]!!.jsonPrimitive.boolean)
        assertEquals("vless 203.0.113.5", hardened.str("name"))
    }

    @Test
    fun `hardening keeps an explicit udp off, leaves non-reality alone and bounds names`() {
        val proxy = buildJsonObject {
            put("type", "trojan")
            put("udp", false)
            put("name", "x".repeat(200))
        }
        val hardened = Hardening.apply(proxy)
        assertFalse(hardened["udp"]!!.jsonPrimitive.boolean)
        assertNull(hardened["reality-opts"])
        assertEquals(Hardening.MAX_NAME, hardened.str("name")!!.length)
    }

    @Test
    fun `share text strips invisible characters and decodes url-safe base64 bodies`() {
        val body = java.util.Base64.getUrlEncoder().encodeToString("${Samples.VLESS_LINK}\n${Samples.HY2_LINK}".toByteArray())
        val decoded = ShareText.decodeBase64Body(ShareText.clean("\u200f$body\ufeff"))!!
        assertEquals(listOf(Samples.VLESS_LINK, Samples.HY2_LINK), ShareText.lines(decoded))
        assertNull(ShareText.decodeBase64Body(Samples.VLESS_LINK))
    }

    @Test
    fun `share text refuses a body over the cap`() {
        val big = "a".repeat(ShareText.MAX_BYTES + 1).byteInputStream()
        assertThrows(ImportException::class.java) { ShareText.readCapped(big) }
    }

    @Test
    fun `subscription headers parse usage, base64 titles and reject plain http`() {
        val usage = SubscriptionFetcher.parseUsage("upload=1024; download=2048; total=10737418240; expire=1767225600")!!
        assertEquals(3072L, usage.upload + usage.download)
        assertEquals(1767225600L, usage.expire)
        assertNull(SubscriptionFetcher.parseUsage("garbage"))
        assertEquals("Kanki VIP", SubscriptionFetcher.decodeTitle("base64:" + java.util.Base64.getEncoder().encodeToString("Kanki VIP".toByteArray())))
        assertThrows(ImportException::class.java) { SubscriptionFetcher.validate("http://example.com/sub") }
        assertThrows(ImportException::class.java) { SubscriptionFetcher.validate("ftp://example.com/sub") }
        assertEquals("example.com", SubscriptionFetcher.validate("https://example.com/sub?token=x").host)
        assertTrue(SubscriptionFetcher.isSubscriptionUrl("https://example.com/s"))
        assertFalse(SubscriptionFetcher.isSubscriptionUrl("https://a.example\nvless://x"))
    }

    @Test
    fun `node reads transport and security from the proxy map`() {
        val proxy = XrayJson.parse(Samples.XRAY_REALITY_XHTTP).first.single()
        val node = Node("1", "n", Hardening.apply(proxy))
        assertEquals("xhttp", node.transport)
        assertEquals("reality", node.security)
        assertTrue(node.supportsUdp)
        assertEquals(2083, node.port)
        val wg = Node("2", "w", WireGuardConf.parse(Samples.AMNEZIA_CONF, "w"))
        assertEquals("udp", wg.transport)
        assertTrue(wg.supportsUdp)
        assertEquals(JsonArray(listOf(JsonPrimitive("0.0.0.0/0"), JsonPrimitive("::/0"))), wg.proxy["allowed-ips"])
    }
}

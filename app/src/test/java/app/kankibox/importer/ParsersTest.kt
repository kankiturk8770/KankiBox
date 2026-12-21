package app.kankibox.importer

import app.kankibox.Samples
import app.kankibox.model.Node
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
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
    fun `xray json tcp with the HTTP header disguise keeps its request path and Host`() {
        val config = """
            {"outbounds": [{"protocol": "vmess", "tag": "HTTP header",
              "settings": {"vnext": [{"address": "192.0.2.60", "port": 80, "users": [{"id": "${Samples.UUID}", "security": "auto"}]}]},
              "streamSettings": {"network": "raw", "rawSettings": {"header": {"type": "http", "request": {"version": "1.1", "method": "GET",
                "path": ["/h"], "headers": {"Host": ["www.example.com", "cdn.example.com"], "Connection": "keep-alive"}}}}}}]}
        """.trimIndent()
        val proxy = XrayJson.parse(config).first.single()
        assertEquals("http", proxy.str("network"))
        val opts = proxy["http-opts"]!!.jsonObject
        assertEquals("GET", opts["method"]!!.jsonPrimitive.content)
        assertEquals(listOf("/h"), opts["path"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("www.example.com", "cdn.example.com"), opts["headers"]!!.jsonObject["Host"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("keep-alive"), opts["headers"]!!.jsonObject["Connection"]!!.jsonArray.map { it.jsonPrimitive.content })
        // Plain TCP stays plain.
        assertNull(XrayJson.parse(config.replace("\"type\": \"http\"", "\"type\": \"none\"")).first.single()["network"])
    }

    @Test
    fun `xray json wireguard outbound imports with its addresses, keys and reserved bytes`() {
        val config = """
            {"outbounds": [{"protocol": "wireguard", "tag": "wg", "settings": {
              "secretKey": "${Samples.PRIVATE_KEY}", "address": ["172.16.0.2/32", "2001:db8::2/128"], "mtu": 1280, "reserved": [1, 2, 3],
              "peers": [{"endpoint": "192.0.2.30:2408", "publicKey": "${Samples.PUBLIC_KEY}", "preSharedKey": "${Samples.PRESHARED}",
                         "allowedIPs": ["0.0.0.0/0", "::/0"], "keepAlive": 25}]}}]}
        """.trimIndent()
        val proxy = XrayJson.parse(config).first.single()
        assertEquals("wireguard", proxy.str("type"))
        assertEquals("192.0.2.30", proxy.str("server"))
        assertEquals("172.16.0.2", proxy.str("ip"))
        assertEquals("2001:db8::2", proxy.str("ipv6"))
        assertEquals(Samples.PRIVATE_KEY, proxy.str("private-key"))
        assertEquals(Samples.PRESHARED, proxy.str("pre-shared-key"))
        assertEquals(25, proxy["persistent-keepalive"]!!.jsonPrimitive.int)
        val (none, skipped) = XrayJson.parse(config.replace("\"172.16.0.2/32\", ", ""))
        assertTrue(none.isEmpty())
        assertEquals(listOf("wg: WireGuard has no IPv4 address"), skipped)
    }

    @Test
    fun `sing-box json is named as such instead of read as an Xray config without protocols`() {
        val singBox = """{"outbounds": [{"type": "vless", "tag": "proxy", "server": "192.0.2.10", "server_port": 443, "uuid": "${Samples.UUID}"},
            {"type": "direct", "tag": "direct"}]}"""
        val error = assertThrows(ImportException::class.java) { XrayJson.parse(singBox) }
        assertEquals("sing-box JSON is not supported: import its share links or a Clash profile", error.message)
    }

    @Test
    fun `malformed xray json is a readable error`() {
        val error = assertThrows(ImportException::class.java) { XrayJson.parse("{\"outbounds\": [") }
        assertTrue(error.message!!.startsWith("JSON is malformed"))
    }

    @Test
    fun `xray json with wrongly typed flags imports instead of crashing`() {
        // Hand-edited configs put objects or arrays where Xray takes a boolean; such a flag reads as unset.
        val config = Samples.XRAY_REALITY_XHTTP.replace("\"security\": \"reality\"", "\"security\": \"tls\", \"tlsSettings\": {\"allowInsecure\": {}}")
            .replace("\"xhttpSettings\": {", "\"xhttpSettings\": {\"extra\": {\"noGRPCHeader\": [true]}, ")
        assertTrue(config.contains("\"noGRPCHeader\": [true]") && config.contains("\"allowInsecure\": {}"))
        val proxy = XrayJson.parse(config).first.single()
        assertNull(proxy["xhttp-opts"]!!.jsonObject["no-grpc-header"])
        assertNull(proxy["skip-cert-verify"])
    }

    @Test
    fun `node fields holding the wrong kind of value read as unset`() {
        val node = Node("1", "n", buildJsonObject {
            put("type", "vless"); putJsonObject("port") { put("x", 1) }; putJsonObject("tls") { }; put("udp", JsonArray(emptyList()))
            putJsonObject("network") { }
        })
        assertEquals(0, node.port)
        assertEquals("none", node.security)
        assertFalse(node.supportsUdp)
        assertEquals("tcp", node.transport)
    }

    @Test
    fun `wireguard link in v2rayNG's format becomes the same proxy as a conf file`() {
        val proxy = WireGuardLink.parse(Samples.WIREGUARD_LINK)
        assertEquals("wireguard", proxy.str("type"))
        assertEquals("\uD83C\uDDE9\uD83C\uDDEA Warp", proxy.str("name"))
        assertEquals("192.0.2.30", proxy.str("server"))
        assertEquals(2408L, proxy["port"]!!.jsonPrimitive.long)
        assertEquals(Samples.PRIVATE_KEY, proxy.str("private-key"))
        assertEquals(Samples.PUBLIC_KEY, proxy.str("public-key"))
        assertEquals("172.16.0.2", proxy.str("ip"))
        assertEquals("2606:4700:110::2", proxy.str("ipv6"))
        assertEquals(listOf(12L, 34L, 56L), proxy["reserved"]!!.jsonArray.map { it.jsonPrimitive.long })
        assertEquals(1280L, proxy["mtu"]!!.jsonPrimitive.long)
        assertTrue(WireGuardLink.isLink("WG://x") && !WireGuardLink.isLink("vless://x"))
    }

    @Test
    fun `wireguard link without a key, peer key or valid reserved is a readable error`() {
        val noKey = assertThrows(ImportException::class.java) { WireGuardLink.parse("wireguard://192.0.2.30:2408?publickey=k") }
        assertEquals("WireGuard link has no private key", noKey.message)
        val noPeer = assertThrows(ImportException::class.java) { WireGuardLink.parse("wireguard://a@192.0.2.30:2408?address=10.0.0.2") }
        assertEquals("WireGuard link has no server public key", noPeer.message)
        assertThrows(ImportException::class.java) { WireGuardLink.parse("wireguard://a@192.0.2.30:2408?publickey=k&reserved=1,2") }
        assertThrows(ImportException::class.java) { WireGuardLink.parse("wireguard://a@192.0.2.30?publickey=k") }
    }

    @Test
    fun `a link escape that is not valid percent-encoding is a readable error`() {
        val masque = assertThrows(ImportException::class.java) { MasqueLink.parse(Samples.MASQUE_H2.replace("publickey=", "publickey=%zz")) }
        assertTrue(masque.message!!.startsWith("MASQUE link is malformed"))
        val wireguard = assertThrows(ImportException::class.java) { WireGuardLink.parse(Samples.WIREGUARD_LINK.replace("publickey=", "publickey=%zz")) }
        assertTrue(wireguard.message!!.startsWith("WireGuard link is malformed"))
        // A raw '%' in a name is kept as written.
        assertEquals("WireGuard 50% off", WireGuardLink.parse(Samples.WIREGUARD_LINK.substringBefore('#') + "#WireGuard 50% off")["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun `hardening drops empty ALPN entries that VMess links carry`() {
        val vmess = buildJsonObject { put("type", "vmess"); put("tls", true); put("alpn", JsonArray(listOf(JsonPrimitive("")))) }
        assertNull(Hardening.apply(vmess)["alpn"])
        val mixed = JsonObject(vmess + ("alpn" to JsonArray(listOf(JsonPrimitive("h2"), JsonPrimitive(" "), JsonPrimitive("http/1.1")))))
        assertEquals(listOf("h2", "http/1.1"), Hardening.apply(mixed)["alpn"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun `hardening seals VMess none and zero with AES-128-GCM, as current Xray clients send them`() {
        for (cipher in listOf("none", "zero", "ZERO")) {
            val vmess = buildJsonObject { put("type", "vmess"); put("server", "192.0.2.10"); put("cipher", cipher) }
            assertEquals(cipher, "aes-128-gcm", Hardening.apply(vmess)["cipher"]!!.jsonPrimitive.content)
        }
        val chosen = buildJsonObject { put("type", "vmess"); put("cipher", "chacha20-poly1305") }
        assertEquals("chacha20-poly1305", Hardening.apply(chosen)["cipher"]!!.jsonPrimitive.content)
        // Shadowsocks `none` is its own protocol and stays as written.
        val ss = buildJsonObject { put("type", "ss"); put("cipher", "none") }
        assertEquals("none", Hardening.apply(ss)["cipher"]!!.jsonPrimitive.content)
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
    fun `a base64 body with CRLF lines decodes to the same lines as with LF`() {
        val crlf = java.util.Base64.getEncoder().encodeToString("${Samples.VLESS_LINK}\r\n${Samples.HY2_LINK}\r\n".toByteArray())
        assertEquals(listOf(Samples.VLESS_LINK, Samples.HY2_LINK), ShareText.lines(ShareText.decodeBase64Body(crlf)!!))
        val control = java.util.Base64.getEncoder().encodeToString("${Samples.VLESS_LINK}\u0007".toByteArray())
        assertNull("control bytes are no text body", ShareText.decodeBase64Body(control))
    }

    @Test
    fun `share text refuses a body over the cap`() {
        val big = "a".repeat(ShareText.MAX_BYTES + 1).byteInputStream()
        assertThrows(ImportException::class.java) { ShareText.readCapped(big) }
    }

    @Test
    fun `subscription headers parse usage and reject plain http`() {
        val usage = SubscriptionFetcher.parseUsage("upload=1024; download=2048; total=10737418240; expire=1767225600")!!
        assertEquals(3072L, usage.upload + usage.download)
        assertEquals(1767225600L, usage.expire)
        assertNull(SubscriptionFetcher.parseUsage("garbage"))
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
        // The core reads an HTTPUpgrade link as ws with the upgrade flag, as Clash writes it.
        val upgrade = Node("3", "u", buildJsonObject {
            put("type", "vless"); put("network", "ws"); putJsonObject("ws-opts") { put("path", "/up"); put("v2ray-http-upgrade", true) }
        })
        assertEquals("httpupgrade", upgrade.transport)
    }
}

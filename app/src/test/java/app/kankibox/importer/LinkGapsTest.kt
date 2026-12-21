package app.kankibox.importer

import app.kankibox.Samples
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** The proxies below are what the core's `convert.decodeLinks` returns for each link (recorded from Concord v0.1.0+3). */
class LinkGapsTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun vmess(json: String) = "vmess://" + Base64.getEncoder().encodeToString(json.toByteArray())
    private fun vmessBody(link: String) = json(Base64.getDecoder().decode(link.removePrefix("vmess://")).decodeToString())
    private fun JsonObject.str(vararg path: String): String? =
        path.dropLast(1).fold(this) { node, key -> node[key]!!.jsonObject }[path.last()]?.jsonPrimitive?.content

    private val userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/65.0.3325.162 Safari/537.36"

    @Test
    fun `trojan REALITY links keep their public key and short id`() {
        val link = "trojan://secret@192.0.2.50:443?security=reality&sni=www.example.com&fp=firefox&pbk=${Samples.REALITY_PUBLIC}" +
            "&sid=6ba85179e30d4fc2&spx=%2F&type=tcp#Trojan REALITY"
        val decoded = json(
            """{"name":"Trojan REALITY","type":"trojan","server":"192.0.2.50","port":"443","password":"secret","udp":true,
            "skip-cert-verify":false,"sni":"www.example.com","network":"tcp","client-fingerprint":"firefox"}""",
        )
        val proxy = Hardening.apply(LinkGaps.complete(LinkGaps.prepare(link), decoded))
        assertEquals(Samples.REALITY_PUBLIC, proxy.str("reality-opts", "public-key"))
        assertEquals("6ba85179e30d4fc2", proxy.str("reality-opts", "short-id"))
        assertTrue(proxy["reality-opts"]!!.jsonObject["support-x25519mlkem768"]!!.jsonPrimitive.boolean)
        assertEquals("firefox", proxy.str("client-fingerprint"))
        // A plain TLS link keeps no stray key as REALITY.
        val tls = link.replace("security=reality", "security=tls")
        assertNull(LinkGaps.complete(tls, decoded)["reality-opts"])
    }

    @Test
    fun `trojan WS and HTTPUpgrade links keep their Host header, XHTTP links their options`() {
        val ws = json(
            """{"name":"Trojan WS","type":"trojan","server":"192.0.2.51","port":"443","password":"secret","udp":true,
            "skip-cert-verify":false,"sni":"www.example.com","network":"ws","ws-opts":{"path":"/ws","headers":{"User-Agent":"$userAgent"}},
            "client-fingerprint":"chrome"}""",
        )
        val wsLink = "trojan://secret@192.0.2.51:443?security=tls&sni=www.example.com&type=ws&host=cdn.example.com&path=%2Fws#Trojan WS"
        val completed = LinkGaps.complete(wsLink, ws)
        assertEquals("cdn.example.com", completed.str("ws-opts", "headers", "Host"))
        assertEquals(userAgent, completed.str("ws-opts", "headers", "User-Agent"))
        assertEquals("/ws", completed.str("ws-opts", "path"))
        assertEquals(ws, LinkGaps.complete(wsLink.replace("&host=cdn.example.com", ""), ws))

        val xhttp = json(
            """{"name":"Trojan XHTTP","type":"trojan","server":"192.0.2.52","port":"443","password":"secret","udp":true,
            "skip-cert-verify":false,"sni":"www.example.com","network":"xhttp","client-fingerprint":"chrome"}""",
        )
        val xhttpLink = "trojan://secret@192.0.2.52:443?security=tls&sni=www.example.com&type=splithttp&host=cdn.example.com&path=%2Fx&mode=auto#X"
        val prepared = LinkGaps.prepare(xhttpLink)
        assertTrue(prepared, "type=xhttp&" in prepared)
        val opts = LinkGaps.complete(prepared, xhttp)["xhttp-opts"]!!.jsonObject
        assertEquals(mapOf("path" to "/x", "host" to "cdn.example.com", "mode" to "auto"), opts.mapValues { it.value.jsonPrimitive.content })
    }

    @Test
    fun `allowInsecure turns off certificate checks for TLS links only, where the link asks`() {
        val decoded = buildJsonObject { put("type", "vless"); put("server", "192.0.2.40"); put("port", "443"); put("tls", true) }
        val link = Samples.VLESS_INSECURE_LINK
        assertTrue(LinkGaps.complete(link, decoded)["skip-cert-verify"]!!.jsonPrimitive.boolean)
        assertTrue(LinkGaps.complete(link.replace("allowInsecure=1", "insecure=true"), decoded)["skip-cert-verify"]!!.jsonPrimitive.boolean)
        assertEquals(decoded, LinkGaps.complete(link.replace("allowInsecure=1", "allowInsecure=0"), decoded))
        // A flag inside the name is no flag, and plain-text servers have no certificate to skip.
        assertEquals(decoded, LinkGaps.complete(link.replace("allowInsecure=1", "x=1") + "&allowInsecure=1", decoded))
        val plain = JsonObject(decoded - "tls")
        assertEquals(plain, LinkGaps.complete(link, plain))
        // Trojan is always TLS; the core reads its `allowInsecure` but not `insecure`.
        val trojan = buildJsonObject { put("type", "trojan"); put("skip-cert-verify", false) }
        assertTrue(LinkGaps.complete("trojan://p@192.0.2.41:443?insecure=1#T", trojan)["skip-cert-verify"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `xray's raw and splithttp spellings are respelled before the core reads them, nothing else is`() {
        val raw = "vless://${Samples.UUID}@192.0.2.55:80?encryption=none&security=none&type=raw&headerType=http&host=www.example.com&path=%2Fh#type=raw"
        assertEquals(raw.replace("&type=raw&", "&type=tcp&"), LinkGaps.prepare(raw))
        assertEquals(Samples.VLESS_LINK, LinkGaps.prepare(Samples.VLESS_LINK))
        assertEquals(Samples.HY2_LINK, LinkGaps.prepare(Samples.HY2_LINK))
        val vmessUrl = "vmess://${Samples.UUID}@192.0.2.58:443?security=tls&type=splithttp&path=%2Fv#U"
        assertEquals(vmessUrl.replace("splithttp", "xhttp"), LinkGaps.prepare(vmessUrl))
    }

    @Test
    fun `VMess JSON links without a name are kept, with their fingerprint, insecure flag and XHTTP options`() {
        val link = vmess(
            """{"v":"2","add":"192.0.2.54","port":"443","id":"${Samples.UUID}","aid":"0","net":"splithttp","type":"stream-up",""" +
                """"host":"cdn.example.com","path":"/vx","tls":"tls","sni":"www.example.com","fp":"safari","allowInsecure":"1"}""",
        )
        val prepared = LinkGaps.prepare(link)
        val body = vmessBody(prepared)
        assertEquals("", body.str("ps"))
        assertEquals("xhttp", body.str("net"))
        assertEquals("/vx", body.str("path"))
        // What the core then returns for the prepared link.
        val decoded = json(
            """{"name":"","type":"vmess","server":"192.0.2.54","port":"443","uuid":"${Samples.UUID}","alterId":"0","udp":true,"xudp":true,
            "tls":true,"skip-cert-verify":false,"cipher":"auto","servername":"www.example.com","network":"xhttp"}""",
        )
        val proxy = Hardening.apply(LinkGaps.complete(prepared, decoded))
        assertEquals("safari", proxy.str("client-fingerprint"))
        assertTrue(proxy["skip-cert-verify"]!!.jsonPrimitive.boolean)
        assertEquals(mapOf("path" to "/vx", "host" to "cdn.example.com", "mode" to "stream-up"), proxy["xhttp-opts"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content })
        assertEquals("vmess 192.0.2.54", proxy.str("name"))
        // A complete VMess JSON link reaches the core unchanged.
        val named = vmess("""{"v":"2","ps":"VM","add":"192.0.2.54","port":"443","id":"${Samples.UUID}","aid":"0","net":"ws","path":"/vm","tls":""}""")
        assertEquals(named, LinkGaps.prepare(named))
    }

    @Test
    fun `transports the core would run as plain TCP are named, the ones it carries pass`() {
        fun proxy(type: String, network: String?) = buildJsonObject { put("type", type); network?.let { put("network", it) } }
        assertEquals("vless over 'kcp' is not supported by this core", Transports.problem(proxy("vless", "kcp")))
        assertEquals("vmess over 'quic' is not supported by this core", Transports.problem(proxy("vmess", "quic")))
        assertEquals("trojan over 'h2' is not supported by this core", Transports.problem(proxy("trojan", "h2")))
        listOf(null, "tcp", "ws", "grpc", "xhttp", "http", "h2").forEach { assertNull(it, Transports.problem(proxy("vless", it))) }
        listOf(null, "tcp", "ws", "grpc", "xhttp").forEach { assertNull(it, Transports.problem(proxy("trojan", it))) }
        assertNull(Transports.problem(proxy("hysteria2", "kcp")))
    }

    @Test
    fun `a TLS link without sni sends its transport's host as v2rayNG does, so a CDN server on an IP connects`() {
        fun vless(network: String) = buildJsonObject {
            put("type", "vless"); put("server", "198.51.100.20"); put("port", "443"); put("tls", true); put("network", network)
        }
        val base = "vless://${Samples.UUID}@198.51.100.20:443?encryption=none&security=tls&fp=chrome"
        assertEquals("cdn.example.com", LinkGaps.complete("$base&type=xhttp&host=cdn.example.com&path=%2Fx#X", vless("xhttp")).str("servername"))
        assertEquals("cdn.example.com", LinkGaps.complete("$base&type=ws&host=cdn.example.com&path=%2F#W", vless("ws")).str("servername"))
        assertEquals("grpc.example.com", LinkGaps.complete("$base&type=grpc&serviceName=s&authority=grpc.example.com#G", vless("grpc")).str("servername"))
        assertEquals("a.example.com", LinkGaps.complete("$base&type=h2&host=a.example.com%2Cb.example.com#H", vless("h2")).str("servername"))
        assertEquals(
            "edge.example.com",
            LinkGaps.complete("$base&type=tcp&headerType=http&host=edge.example.com#T", vless("tcp")).str("servername"),
        )
        // A link's own sni wins; a host that is an address, or none, leaves the core's own choice.
        val named = JsonObject(vless("xhttp") + ("servername" to JsonPrimitive("sni.example.com")))
        assertEquals(named, LinkGaps.complete("$base&sni=sni.example.com&type=xhttp&host=cdn.example.com#X", named))
        assertEquals(vless("ws"), LinkGaps.complete("$base&type=ws&host=192.0.2.9#W", vless("ws")))
        assertEquals(vless("ws"), LinkGaps.complete("$base&type=ws#W", vless("ws")))
        // Plain text has no hello to name.
        val plain = JsonObject(vless("ws") - "tls")
        assertEquals(plain, LinkGaps.complete("$base&type=ws&host=cdn.example.com#W".replace("security=tls", "security=none"), plain))

        val trojan = json("""{"type":"trojan","server":"198.51.100.21","port":"443","password":"p","network":"ws","ws-opts":{"path":"/t"}}""")
        val completed = LinkGaps.complete("trojan://p@198.51.100.21:443?security=tls&type=ws&host=cdn.example.com&path=%2Ft#T", trojan)
        assertEquals("cdn.example.com", completed.str("sni"))

        val vmessGrpc = vmess("""{"v":"2","ps":"V","add":"198.51.100.22","port":"443","id":"${Samples.UUID}","net":"grpc","host":"grpc.example.com","path":"s","tls":"tls"}""")
        val vmessProxy = json("""{"type":"vmess","server":"198.51.100.22","port":"443","tls":true,"network":"grpc"}""")
        assertEquals("grpc.example.com", LinkGaps.complete(vmessGrpc, vmessProxy).str("servername"))
    }

    @Test
    fun `allow_insecure is read like allowInsecure, as v2rayNG reads it`() {
        val decoded = buildJsonObject { put("type", "vless"); put("server", "192.0.2.40"); put("port", "443"); put("tls", true) }
        val link = Samples.VLESS_INSECURE_LINK.replace("allowInsecure=1", "allow_insecure=1")
        assertTrue(LinkGaps.complete(link, decoded)["skip-cert-verify"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `TUIC, Hysteria 2 and AnyTLS links keep v2rayNG's insecure flag in every spelling`() {
        val tuic = json(
            """{"name":"TUIC","type":"tuic","server":"192.0.2.60","port":"443","udp":true,"uuid":"${Samples.UUID}","password":"secret",
            "alpn":["h3"],"sni":"www.example.com"}""",
        )
        for (flag in listOf("allow_insecure=1", "allowInsecure=1", "insecure=true")) {
            val link = "tuic://${Samples.UUID}:secret@192.0.2.60:443?congestion_control=bbr&alpn=h3&sni=www.example.com&$flag#TUIC"
            assertTrue(flag, LinkGaps.complete(link, tuic)["skip-cert-verify"]!!.jsonPrimitive.boolean)
        }
        val checked = "tuic://${Samples.UUID}:secret@192.0.2.60:443?sni=www.example.com&allow_insecure=0#TUIC"
        assertEquals(tuic, LinkGaps.complete(checked, tuic))

        val hy2 = json("""{"name":"HY2","type":"hysteria2","server":"192.0.2.61","port":"443","sni":"www.example.com","skip-cert-verify":false}""")
        val hy2Link = "hy2://secret@192.0.2.61:443/?sni=www.example.com&allowInsecure=1#HY2"
        assertTrue(LinkGaps.complete(hy2Link, hy2)["skip-cert-verify"]!!.jsonPrimitive.boolean)

        val anytls = json("""{"name":"AnyTLS","type":"anytls","server":"192.0.2.62","port":443,"password":"secret","skip-cert-verify":false}""")
        val anytlsLink = "anytls://secret@192.0.2.62:443/?sni=www.example.com&insecure=true#AnyTLS"
        assertTrue(LinkGaps.complete(anytlsLink, anytls)["skip-cert-verify"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `shared links carry what the core's writer leaves out, and read back to the same server`() {
        // What `convert.encodeLinks` writes for a Trojan REALITY server from a file: TLS over plain TCP.
        val reality = json(
            """{"name":"Trojan REALITY","type":"trojan","server":"192.0.2.50","port":443,"password":"secret","sni":"www.example.com",
            "client-fingerprint":"chrome","reality-opts":{"public-key":"${Samples.REALITY_PUBLIC}","short-id":"6ba85179e30d4fc2"}}""",
        )
        val written = "trojan://secret@192.0.2.50:443?fp=chrome&sni=www.example.com#Trojan%20REALITY"
        val shared = LinkGaps.shareable(reality, written)
        assertEquals("$written".substringBefore('#') + "&security=reality&pbk=${Samples.REALITY_PUBLIC}&sid=6ba85179e30d4fc2#Trojan%20REALITY", shared)
        val decoded = json(
            """{"name":"Trojan REALITY","type":"trojan","server":"192.0.2.50","port":"443","password":"secret","udp":true,
            "skip-cert-verify":false,"sni":"www.example.com","client-fingerprint":"chrome"}""",
        )
        assertEquals(Samples.REALITY_PUBLIC, LinkGaps.complete(LinkGaps.prepare(shared), decoded).str("reality-opts", "public-key"))

        val xhttp = json(
            """{"type":"trojan","server":"192.0.2.51","port":443,"password":"secret","sni":"www.example.com","network":"xhttp",
            "xhttp-opts":{"path":"/x h","host":"cdn.example.com","mode":"stream-one"}}""",
        )
        assertEquals(
            "trojan://secret@192.0.2.51:443?sni=www.example.com&type=xhttp&path=%2Fx%20h&host=cdn.example.com&mode=stream-one",
            LinkGaps.shareable(xhttp, "trojan://secret@192.0.2.51:443?sni=www.example.com"),
        )

        val vless = buildJsonObject { put("type", "vless"); put("tls", true); put("skip-cert-verify", true) }
        assertEquals("vless://u@192.0.2.40:443?security=tls&allowInsecure=1#A", LinkGaps.shareable(vless, "vless://u@192.0.2.40:443?security=tls#A"))
        // A key the core wrote stays as it is, and a server that checks its certificate gets no flag.
        assertEquals("vless://u@192.0.2.40:443?AllowInsecure=0", LinkGaps.shareable(vless, "vless://u@192.0.2.40:443?AllowInsecure=0"))
        val checked = buildJsonObject { put("type", "vless"); put("tls", true) }
        assertEquals("vless://u@192.0.2.40:443?security=tls", LinkGaps.shareable(checked, "vless://u@192.0.2.40:443?security=tls"))

        val tuic = buildJsonObject { put("type", "tuic"); put("skip-cert-verify", true) }
        assertEquals("tuic://u:p@192.0.2.60:443?allow_insecure=1", LinkGaps.shareable(tuic, "tuic://u:p@192.0.2.60:443"))

        val vmessLink = vmess("""{"v":"2","ps":"V","add":"192.0.2.70","port":"443","id":"${Samples.UUID}","net":"ws","tls":"tls"}""")
        val vmessProxy = buildJsonObject { put("type", "vmess"); put("tls", true); put("skip-cert-verify", true) }
        assertTrue(vmessBody(LinkGaps.shareable(vmessProxy, vmessLink))["allowInsecure"]!!.jsonPrimitive.boolean)
        assertEquals(
            "vmess://${Samples.UUID}@192.0.2.70:443?security=tls&type=ws&allowInsecure=1#V",
            LinkGaps.shareable(vmessProxy, "vmess://${Samples.UUID}@192.0.2.70:443?security=tls&type=ws#V"),
        )
        assertEquals("", LinkGaps.shareable(vless, ""))
    }
}

package app.kankibox.editor

import app.kankibox.Samples
import app.kankibox.importer.Hardening
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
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
 * Every form, filled in as a user would, is also written to `app/build/test-profiles/forms.yaml`,
 * where `scripts/check-profiles.sh` has the real core read each proxy: a key the core does not
 * know, or a value it refuses, fails the build.
 */
class ProxyFormsTest {
    /** What a user types where an example hint is not a usable value (keys, secrets, ids). */
    private val typed = mapOf(
        "server" to "192.0.2.10",
        "port" to "443",
        "uuid" to Samples.UUID,
        "password" to "secret",
        "psk" to "secret",
        "auth-str" to "secret",
        "token" to "secret",
        "obfs-password" to "secret",
        "plugin-opts.password" to "secret",
        "username" to "user",
        "private-key" to Samples.PRIVATE_KEY,
        "public-key" to Samples.PUBLIC_KEY,
        "pre-shared-key" to Samples.PRESHARED,
        "grpc-opts.grpc-service-name" to "tunnel",
        "obfs" to "salamander",
        "ca" to Samples.TEST_CA,
    )

    /**
     * [values] completed the way a user fills a form top to bottom: every field shown is given its
     * typed value or its example hint, until no new field appears.
     */
    private fun filled(form: ProxyForm, values: Map<String, String>): Map<String, String> {
        var out = form.initialValues() + values
        while (true) {
            val next = out + form.shown(out).filter { it.key !in out }.mapNotNull { field ->
                val value = typed[field.key]?.takeIf { field.kind != FieldKind.CHOICE || it in field.choices }
                    ?: field.hint.takeIf { it.isNotEmpty() && field.kind !in setOf(FieldKind.MULTILINE, FieldKind.SECRET) && !it.startsWith("xxxx") }
                    ?: return@mapNotNull null
                field.key to value
            }
            if (next == out) return out
            out = next
        }
    }

    private fun form(type: String) = requireNotNull(ProxyForms.of(type)) { "no form for $type" }

    /** Every form, and every transport, plugin and security choice of the forms that have them. */
    private val samples: List<Pair<String, Map<String, String>>> = buildList {
        for (type in ProxyForms.types) add(type to mapOf("name" to "form $type"))
        for (network in listOf("ws", "httpupgrade", "grpc", "h2", "http", "xhttp")) {
            add("vless" to mapOf("network" to network, "tls" to "true"))
            add("vmess" to mapOf("network" to network, "tls" to "true", "alterId" to "0"))
        }
        for (network in listOf("ws", "httpupgrade", "grpc", "xhttp")) add("trojan" to mapOf("network" to network))
        add("vless" to mapOf("tls" to "true", "flow" to "xtls-rprx-vision", "servername" to "www.example.com", "reality-opts.public-key" to Samples.REALITY_PUBLIC, "reality-opts.short-id" to "0123abcd"))
        add("ss" to mapOf("plugin" to "obfs", "plugin-opts.mode" to "http"))
        add("ss" to mapOf("plugin" to "v2ray-plugin", "plugin-opts.mode" to "websocket", "plugin-opts.tls" to "true"))
        add("ss" to mapOf("plugin" to "shadow-tls", "plugin-opts.host" to "www.example.com", "plugin-opts.version" to "3"))
        add("hysteria2" to mapOf("ports" to "", "obfs" to "salamander"))
        add("wireguard" to mapOf("remote-dns-resolve" to "true", "amnezia-wg-option.jc" to "4", "amnezia-wg-option.jmin" to "40", "amnezia-wg-option.jmax" to "70"))
        add("socks5" to mapOf("tls" to "true"))
        add("http" to mapOf("tls" to "true"))
        add("naive" to mapOf("quic" to "true"))
        add("snell" to mapOf("version" to "4", "obfs-opts.mode" to "tls"))
        add("gost-relay" to mapOf("tls" to "true"))
        add("vless" to mapOf("smux.enabled" to "true", "smux.protocol" to "smux"))
        add("vmess" to mapOf("smux.enabled" to "true", "smux.protocol" to "yamux", "alterId" to "0"))
        add("trojan" to mapOf("smux.enabled" to "true"))
        add("ss" to mapOf("smux.enabled" to "true", "smux.padding" to "true"))
    }

    @Test
    fun `multiplex is written as the core reads it, and left out under Vision`() {
        val form = form("vless")
        val values = filled(form, mapOf("smux.enabled" to "true", "smux.protocol" to "smux"))
        val muxed = form.build(values, buildJsonObject { put("name", "Muxed") })
        assertEquals(buildJsonObject { put("enabled", true); put("protocol", "smux"); put("max-connections", 4) }, muxed["smux"])
        // Off by default: an Xray server refuses sing-mux, so a new server never has it.
        assertNull(form.build(filled(form, emptyMap()), buildJsonObject { put("name", "Plain") })["smux"])
        val vision = values + ("flow" to "xtls-rprx-vision")
        assertTrue(form.shown(vision).none { it.key.startsWith("smux.") })
        assertNull(form.build(vision, muxed)["smux"])
    }

    @Test
    fun `every form builds a proxy the core reads, and reads back what it wrote`() {
        val built = samples.mapIndexed { index, (type, given) ->
            val form = form(type)
            val values = filled(form, given - "name")
            assertTrue("$type: ${form.problems(values)} in $values", form.problems(values).isEmpty())
            val proxy = form.build(values, buildJsonObject { put("name", "${given["name"] ?: type} $index") })
            // What the form shows is what it wrote, field by field.
            val shown = form.shown(values).map { it.key }.toSet()
            fun set(of: Map<String, String>) = of.filter { (key, value) -> key in shown && value.isNotBlank() && value != "false" }
            assertEquals(type, set(values), set(form.valuesOf(proxy)))
            Hardening.apply(proxy, keepName = true)
        }
        val names = built.map { it["name"]!!.jsonPrimitive.content }
        val profile = buildJsonObject {
            put("mixed-port", 0)
            put("proxies", JsonArray(built))
            put("proxy-groups", buildJsonArray { add(buildJsonObject { put("name", "All"); put("type", "select"); put("proxies", JsonArray(names.map(::JsonPrimitive))) }) })
            put("rules", buildJsonArray { add(JsonPrimitive("MATCH,All")) })
        }
        File(File("build/test-profiles").apply { mkdirs() }, "forms.yaml").writeText(profile.toString())
        assertEquals(ProxyForms.types.toSet(), built.map { it["type"]!!.jsonPrimitive.content }.toSet())
    }

    @Test
    fun `saving keeps what the form does not edit and drops what the new choice hides`() {
        val form = form("vless")
        val saved = buildJsonObject {
            put("name", "Home"); put("type", "vless"); put("server", "192.0.2.10"); put("port", 443); put("uuid", Samples.UUID)
            put("network", "ws"); putJsonObject("ws-opts") { put("path", "/ws"); putJsonObject("headers") { put("Host", "cdn.example.com"); put("User-Agent", "x") } }
            putJsonObject("smux") { put("enabled", true) }
            put("tls", true); put("servername", "cdn.example.com")
        }
        val values = form.valuesOf(saved)
        assertEquals("/ws", values["ws-opts.path"])
        assertEquals("cdn.example.com", values["ws-opts.headers.Host"])

        // Moving to gRPC drops the WebSocket path and Host, keeps the header the form does not edit.
        val grpc = form.build(values + ("network" to "grpc") + ("grpc-opts.grpc-service-name" to "tunnel"), saved)
        assertEquals("grpc", grpc["network"]!!.jsonPrimitive.content)
        assertEquals(buildJsonObject { putJsonObject("headers") { put("User-Agent", "x") } }, grpc["ws-opts"])
        assertEquals("tunnel", grpc["grpc-opts"]!!.jsonObject["grpc-service-name"]!!.jsonPrimitive.content)
        assertEquals(saved["smux"], grpc["smux"])
        assertEquals("Home", grpc["name"]!!.jsonPrimitive.content)

        // Turning TLS off drops every TLS option with it.
        val plain = form.build(values + ("tls" to "false"), saved)
        assertNull(plain["tls"])
        assertNull(plain["servername"])

        // UDP turned off is written as off, or the import defaults would turn it back on.
        val noUdp = form.build(values + ("udp" to "false"), saved)
        assertEquals(JsonPrimitive(false), noUdp["udp"])
        assertEquals(JsonPrimitive(false), Hardening.apply(noUdp)["udp"])
    }

    @Test
    fun `HTTPUpgrade as the core's link reader spells it shows and saves as HTTPUpgrade`() {
        val form = form("vless")
        // What `convert.decodeLinks` returns for a `type=httpupgrade` link.
        val imported = buildJsonObject {
            put("name", "Upgrade"); put("type", "vless"); put("server", "192.0.2.10"); put("port", 80); put("uuid", Samples.UUID)
            put("network", "ws"); putJsonObject("ws-opts") { put("path", "/up"); put("v2ray-http-upgrade", true); putJsonObject("headers") { put("Host", "cdn.example.com") } }
        }
        val values = form.valuesOf(imported)
        assertEquals("httpupgrade", values["network"])
        assertEquals("/up", values["ws-opts.path"])

        // Typed again into an empty form, or saved over the import, it stays HTTPUpgrade.
        for (built in listOf(form.build(values), form.build(values, imported))) {
            assertEquals("httpupgrade", built["network"]!!.jsonPrimitive.content)
            assertNull(built["ws-opts"]!!.jsonObject["v2ray-http-upgrade"])
            assertEquals("cdn.example.com", built["ws-opts"]!!.jsonObject["headers"]!!.jsonObject["Host"]!!.jsonPrimitive.content)
        }
        // Choosing WebSocket makes it WebSocket.
        val ws = form.build(values + ("network" to "ws"), imported)
        assertEquals("ws", ws["network"]!!.jsonPrimitive.content)
        assertNull(ws["ws-opts"]!!.jsonObject["v2ray-http-upgrade"])
    }

    @Test
    fun `a value the form cannot show is never overwritten`() {
        val form = form("hysteria2")
        // An older profile wrote `ports` as a list; the form edits text, so it leaves it alone.
        val saved = buildJsonObject { put("type", "hysteria2"); put("server", "192.0.2.10"); putJsonObject("ports") { put("from", 1) } }
        val built = form.build(form.valuesOf(saved) + ("password" to "secret"), saved)
        assertEquals(saved["ports"], built["ports"])
    }

    @Test
    fun `missing and malformed values are named before anything is saved`() {
        val wireguard = form("wireguard")
        val problems = wireguard.problems(mapOf("server" to "192.0.2.10", "port" to "70000", "mtu" to "12a", "reserved" to "1, 300, 2"))
        assertEquals(FieldProblem.PORT, problems["port"])
        assertEquals(FieldProblem.NUMBER, problems["mtu"])
        assertEquals(FieldProblem.BYTES, problems["reserved"])
        assertEquals(FieldProblem.REQUIRED, problems["private-key"])
        assertFalse("a hidden field is not checked", "dns" in problems)

        val hysteria2 = form("hysteria2")
        assertEquals(FieldProblem.ONE_OF, hysteria2.problems(mapOf("server" to "192.0.2.10"))["ports"])
        assertTrue(hysteria2.problems(mapOf("server" to "192.0.2.10", "ports" to "443,8443")).isEmpty())

        // Reserved bytes as numbers become a list; base64 stays text.
        assertEquals(buildJsonArray { add(JsonPrimitive(1)); add(JsonPrimitive(2)); add(JsonPrimitive(3)) }, wireguard.build(mapOf("reserved" to "1, 2, 3"))["reserved"])
        assertEquals(JsonPrimitive("AQID"), wireguard.build(mapOf("reserved" to "AQID"))["reserved"])
    }

    @Test
    fun `every type the core runs as a server has a form, and only those`() {
        // Concord schema/config-schema.json proxy-types t0 and t1, without the routing targets.
        val runnable = setOf(
            "ss", "vmess", "vless", "trojan", "hysteria2", "tuic", "anytls", "socks5", "http", "wireguard", "masque", "openvpn",
            "hysteria", "ssr", "snell", "mieru", "ssh", "shadowquic", "gost-relay", "naive",
        )
        assertEquals(runnable, ProxyForms.types.toSet())
        assertEquals(ProxyForms.types.size, ProxyForms.families.sumOf { it.second.size })
    }
}

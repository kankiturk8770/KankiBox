package app.kankibox.app

import app.kankibox.model.CoreOptions
import app.kankibox.model.Node
import app.kankibox.model.Settings
import app.kankibox.model.Subscription
import app.kankibox.store.AppState
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTest {
    private val uuid = "4c1d6e2a-9f0b-4d7e-8a3c-2b5f6e7d8c9a"
    private val password = "kankibox-test-password-0001"
    private val subscription = "https://sub.example.com/api/v1/client/subscribe?token=0123456789abcdef"

    private val state = AppState(
        nodes = listOf(
            Node("a", "DE 1", buildJsonObject {
                put("name", "DE 1"); put("type", "vless"); put("server", "203.0.113.9"); put("port", 443); put("uuid", uuid)
            }, group = "s1"),
            Node("b", "NL 1", buildJsonObject {
                put("name", "NL 1"); put("type", "trojan"); put("server", "nl.example.net"); put("port", 443); put("password", password)
            }),
        ),
        subscriptions = listOf(Subscription("s1", "sub-1", subscription)),
        settings = Settings(
            core = CoreOptions(
                fakeIpRange = "198.18.0.1/16",
                ntp = true,
                ntpServer = "ntp.example.org",
                override = buildJsonObject { put("experimental", buildJsonObject { put("quic-go-disable-gso", true) }) },
            ),
        ),
    )

    private val capabilities = buildJsonObject {
        put("implementation", "concord")
        put("proxyTypes", buildJsonArray { add(JsonPrimitive("vless")); add(JsonPrimitive("trojan")) })
    }

    private val general = buildJsonObject {
        put("mode", "rule")
        put("unifiedDelay", true)
        put("tcpConcurrent", true)
        put("authentication", buildJsonArray { add(JsonPrimitive("user:$password")) })
        put("interfaceName", "wlan-secret-name")
    }

    @Test
    fun `the file says what the core runs and what is set, never where or with what`() {
        val log = "core: dial 203.0.113.9:443 for DE 1 failed\ncore: trojan nl.example.net:443 auth $password\nfetch $subscription"
        val out = Diagnostics.render("device test", Result.success(capabilities), Result.success(general), state, log)

        for (secret in listOf(uuid, password, subscription, "sub.example.com", "203.0.113.9", "nl.example.net", "ntp.example.org", "198.18.0.1/16", "0123456789abcdef")) {
            assertFalse("$secret leaked:\n$out", secret in out)
        }
        assertTrue(out, "== Core capabilities ==" in out && "\"implementation\": \"concord\"" in out && "\"trojan\"" in out)
        assertTrue(out, "== Core in force ==" in out && "mode \"rule\"" in out && "unifiedDelay true" in out && "tcpConcurrent true" in out)
        assertFalse(out, "wlan-secret-name" in out)
        assertTrue(out, "2 servers: " in out && "vless 1" in out && "trojan 1" in out)
        assertTrue(out, "1 subscriptions" in out)
        assertTrue(out, "core options changed: fakeIpRange, ntp, ntpServer" in out)
        assertTrue(out, "core override keys: experimental" in out)
        assertTrue(out, "test url default" in out)
        assertTrue(out, "203.*.*.9:443 for DE 1 failed" in out)
    }

    @Test
    fun `a core that cannot answer still leaves a file to send`() {
        val stopped = Result.failure<JsonObject>(IllegalStateException("core stopped"))
        val out = Diagnostics.render("device test", stopped, stopped, AppState(), "")
        assertTrue(out, "unavailable: core stopped" in out)
        assertTrue(out, "core options changed: none" in out)
        assertTrue(out, "0 servers" in out)
    }

    @Test
    fun `only options moved off their defaults are named`() {
        assertEquals(emptyList<String>(), Diagnostics.changedOptions(CoreOptions()))
        assertEquals(listOf("tcpConcurrent", "unifiedDelay"), Diagnostics.changedOptions(CoreOptions(unifiedDelay = false, tcpConcurrent = false)))
    }
}

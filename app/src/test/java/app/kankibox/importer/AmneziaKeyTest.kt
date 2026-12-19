package app.kankibox.importer

import app.kankibox.Samples
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Base64
import java.util.zip.Deflater

/** Keys built the way AmneziaVPN shares them: qCompress (big-endian length + zlib) of the JSON, in base64url. */
class AmneziaKeyTest {
    private val awgConf = Samples.AMNEZIA_CONF.replace("DNS = 1.1.1.1, 1.0.0.1", "DNS = \$PRIMARY_DNS, \$SECONDARY_DNS")

    private fun description(vararg containers: JsonObject) = buildJsonObject {
        put("containers", buildJsonArray { containers.forEach { add(it) } })
        put("defaultContainer", "amnezia-awg")
        put("description", "Frankfurt")
        put("dns1", "9.9.9.9")
        put("dns2", "149.112.112.112")
        put("hostName", "192.0.2.10")
    }.toString()

    private fun container(kind: String, protocol: String, lastConfig: String) = buildJsonObject {
        put("container", kind)
        putJsonObject(protocol) { put("last_config", lastConfig); put("port", "51820"); put("transport_proto", "udp") }
    }

    private fun qCompress(data: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(data)
        deflater.finish()
        val out = ByteArrayOutputStream()
        out.write(ByteBuffer.allocate(4).putInt(data.size).array())
        val buffer = ByteArray(1024)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        return out.toByteArray()
    }

    private fun key(json: String, compressed: Boolean = true): String {
        val bytes = json.encodeToByteArray()
        return "vpn://" + Base64.getUrlEncoder().withoutPadding().encodeToString(if (compressed) qCompress(bytes) else bytes)
    }

    @Test
    fun `an AmneziaWG key becomes the same proxy as its conf file, with the key's DNS`() {
        val lastConfig = buildJsonObject { put("config", awgConf); put("hostName", "192.0.2.10"); put("port", 51820) }.toString()
        val (proxies, skipped) = AmneziaKey.parse(key(description(container("amnezia-awg", "awg", lastConfig))))
        val proxy = proxies.single()
        val fromConf = WireGuardConf.parse(Samples.AMNEZIA_CONF, "Frankfurt AmneziaWG")
        assertEquals(JsonObject(fromConf - "dns"), JsonObject(proxy - "dns"))
        assertEquals(listOf("9.9.9.9", "149.112.112.112"), proxy["dns"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("Frankfurt AmneziaWG", proxy["name"]!!.jsonPrimitive.content)
        assertTrue(skipped.isEmpty())
        // AmneziaVPN reads uncompressed keys too.
        assertEquals(proxies, AmneziaKey.parse(key(description(container("amnezia-awg", "awg", lastConfig)), compressed = false)).first)
    }

    @Test
    fun `xray containers are read as xray configs, containers the core cannot run are left out with why`() {
        val (proxies, skipped) = AmneziaKey.parse(
            key(
                description(
                    container("amnezia-openvpn", "openvpn", "client\nremote 192.0.2.10 1194"),
                    container("amnezia-xray", "xray", Samples.XRAY_REALITY_XHTTP),
                ),
            ),
        )
        assertEquals("vless", proxies.single()["type"]!!.jsonPrimitive.content)
        assertEquals(listOf("Amnezia container 'amnezia-openvpn' is not supported by this core"), skipped)
    }

    @Test
    fun `keys that hold no server config are readable errors`() {
        val onlyOpenVpn = description(container("amnezia-openvpn", "openvpn", "client"))
        assertEquals(
            "Amnezia container 'amnezia-openvpn' is not supported by this core",
            assertThrows(ImportException::class.java) { AmneziaKey.parse(key(onlyOpenVpn)) }.message,
        )
        // A premium-service key carries an API token, not a server.
        val apiOnly = buildJsonObject { put("api_key", JsonPrimitive("x")); put("description", "Premium") }.toString()
        assertTrue(assertThrows(ImportException::class.java) { AmneziaKey.parse(key(apiOnly)) }.message!!.startsWith("Amnezia key has no server config"))
        assertThrows(ImportException::class.java) { AmneziaKey.parse("vpn://%%%") }
        assertThrows(ImportException::class.java) { AmneziaKey.parse(key("not json")) }
        assertTrue(AmneziaKey.isKey("VPN://abc") && !AmneziaKey.isKey("vless://abc"))
    }
}

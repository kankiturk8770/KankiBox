package app.kankibox.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactTest {
    private val uuid = "1b671a64-40d5-491e-99b0-da01ff1f3341"
    private val key = "SePn3dDHl5yqCDv8jT6vL0rKqzHmuQ1J7wqXJ1xtrkU"

    @Test
    fun `a log line keeps what went wrong and hides where and with what`() {
        val line = "core: dial vless://$uuid@203.0.113.45:443?pbk=$key#DE failed; " +
            "tcp 198.51.100.7:8443 -> edge.example.com i/o timeout; id $uuid; pbk $key; " +
            "via [2001:db8:85a3::8a2e:370:7334]:443; read state.yaml and geoip.metadb"
        val out = Redact.log(line)
        for (secret in listOf(uuid, key, "203.0.113.45", "198.51.100.7", "edge.example.com", "2001:db8:85a3", "8a2e:370:7334")) {
            assertFalse("$secret leaked: $out", secret in out)
        }
        assertTrue(out, "vless://<link>" in out)
        assertTrue(out, "198.*.*.7:8443" in out)
        assertTrue(out, "edg***.com" in out)
        assertTrue(out, "id <uuid>" in out)
        assertTrue(out, "pbk <key>" in out)
        assertTrue(out, "[2001:…]:443" in out)
        assertTrue(out, "i/o timeout" in out)
        assertTrue(out, "state.yaml" in out && "geoip.metadb" in out)
    }

    @Test
    fun `plain words, times and versions pass through`() {
        val line = "12:04:31.250 W app: delay test of 15 servers took 1200 ms (core 0.1.0)"
        assertEquals(line, Redact.log(line))
    }
}

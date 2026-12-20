package app.kankibox.ui

import app.kankibox.profile.CustomRule
import app.kankibox.ui.screens.Validation
import app.kankibox.ui.screens.flag
import app.kankibox.ui.screens.maskedAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidationTest {
    @Test
    fun `dns servers accept ips and secure schemes and refuse junk`() {
        listOf("1.1.1.1", "https://1.1.1.1/dns-query", "tls://dns.example.com", "quic://dns.example.com:853", "[2606:4700::1111]", "udp://9.9.9.9:53")
            .forEach { assertTrue(it, Validation.dnsServer(it)) }
        listOf("999.1.1.1", "ftp://x", "https://", "dns.example.com", "tls://-bad-.com").forEach { assertFalse(it, Validation.dnsServer(it)) }
        assertNull(Validation.dns("1.1.1.1, https://8.8.8.8/dns-query", "e"))
        assertEquals("e", Validation.dns("", "e"))
        assertEquals("e", Validation.dns((1..9).joinToString(",") { "1.1.1.$it" }, "e"))
    }

    @Test
    fun `the list hides the middle of server addresses`() {
        assertEquals("203.*.*.45:443", maskedAddress("203.0.113.45", 443))
        assertEquals("edg***.com:8443", maskedAddress("edge.example.com", 8443))
        assertEquals("a.io:80", maskedAddress("a.io", 80))
        assertEquals("[200***8::1]:443", maskedAddress("2001:db8::1", 443))
        // A name that only looks like an address keeps the general rule.
        assertEquals("1.2***.b.c:443", maskedAddress("1.2.a.b.c", 443))
    }

    @Test
    fun `numbers stay in range`() {
        assertNull(Validation.mtu("1500", "e"))
        assertEquals("e", Validation.mtu("1279", "e"))
        assertEquals("e", Validation.port("80", "e"))
        assertNull(Validation.port("10808", "e"))
        assertEquals("e", Validation.timeout("abc", "e"))
    }

    @Test
    fun `custom rules are normalized and unknown types or targets are refused`() {
        assertEquals("DOMAIN-SUFFIX,example.com,PROXY", CustomRule.normalize(" domain-suffix , example.com , proxy "))
        assertEquals("IP-CIDR,192.0.2.0/24,DIRECT,no-resolve", CustomRule.normalize("IP-CIDR,192.0.2.0/24,DIRECT,NO-RESOLVE"))
        assertNull(CustomRule.normalize("DOMAIN,example.com,SOMEWHERE"))
        assertNull(CustomRule.normalize("SCRIPT,x,DIRECT"))
        assertNull(CustomRule.normalize("DOMAIN,exa mple.com,DIRECT"))
        assertNull(CustomRule.normalize("MATCH,PROXY"))
    }

    @Test
    fun `cloudflare trace and country flags`() {
        val exit = MainViewModel.parseTrace("fl=1\nip=198.51.100.7\nloc=SE\nwarp=off")!!
        assertEquals("198.51.100.7", exit.ip)
        assertEquals("SE", exit.country)
        assertNull(MainViewModel.parseTrace("nothing"))
        assertEquals("🇸🇪", flag("SE"))
        assertEquals("", flag("xx"))
    }
}

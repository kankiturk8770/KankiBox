package app.kankibox.vpn

import app.kankibox.model.PerAppMode
import app.kankibox.model.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TunConfigTest {
    @Test
    fun `IPv6 is routed into the tunnel even when it is off, so it cannot leak`() {
        val tun = TunConfig.from(Settings(ipv6 = false), "app.kankibox")
        assertTrue("::" to 0 in tun.routes)
        assertTrue("0.0.0.0" to 0 in tun.routes)
        assertEquals(listOf("198.18.0.1/30", "fdfe:dcba:9876::1/126"), tun.coreAddresses)
        assertEquals(listOf("0.0.0.0"), TunConfig.CORE_DNS)
    }

    @Test
    fun `only-selected mode always lets the app itself through and bypass mode never excludes it`() {
        val picked = setOf("org.example.browser", "app.kankibox")
        val only = TunConfig.from(Settings(perAppMode = PerAppMode.ONLY_SELECTED, perAppPackages = setOf("org.example.browser")), "app.kankibox")
        assertEquals(picked, only.allowed)
        assertTrue(only.disallowed.isEmpty())
        val bypass = TunConfig.from(Settings(perAppMode = PerAppMode.BYPASS_SELECTED, perAppPackages = picked), "app.kankibox")
        assertEquals(setOf("org.example.browser"), bypass.disallowed)
        assertTrue(bypass.allowed.isEmpty())
        val off = TunConfig.from(Settings(perAppPackages = picked), "app.kankibox")
        assertTrue(off.allowed.isEmpty() && off.disallowed.isEmpty())
    }

    @Test
    fun `an out of range MTU is clamped`() {
        assertEquals(Settings.MIN_MTU, TunConfig.from(Settings(mtu = 500), "p").mtu)
        assertEquals(Settings.MAX_MTU, TunConfig.from(Settings(mtu = 100_000), "p").mtu)
    }
}

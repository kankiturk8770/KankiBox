package app.kankibox.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class AppLogTest {
    @get:Rule val temp = TemporaryFolder()
    private val previousHandler = Thread.getDefaultUncaughtExceptionHandler()

    @Before
    fun clear() = AppLog.clear()

    @After
    fun restore() {
        Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        AppLog.clear()
    }

    @Test
    fun `the log keeps only the newest lines`() {
        repeat(AppLog.MAX_LINES + 25) { AppLog.i("line $it") }
        val lines = AppLog.all.value
        assertEquals(AppLog.MAX_LINES, lines.size)
        assertEquals("line 25", lines.first().text)
        assertEquals("line ${AppLog.MAX_LINES + 24}", lines.last().text)
    }

    @Test
    fun `an error is logged with its type, message and causes`() {
        AppLog.e("vpn: connect failed at: open the tunnel", IllegalStateException("no tun", IOException("permission denied")))
        val line = AppLog.all.value.single()
        assertEquals(AppLog.Level.ERROR, line.level)
        assertEquals("vpn: connect failed at: open the tunnel (IllegalStateException: no tun <- IOException: permission denied)", line.text)
    }

    @Test
    fun `core levels map to the app's, unknown ones read as info`() {
        AppLog.core("warning", "a")
        AppLog.core("ERROR", "b")
        AppLog.core("debug", "c")
        AppLog.core("whatever", "d")
        assertEquals(
            listOf(AppLog.Level.WARN, AppLog.Level.ERROR, AppLog.Level.DEBUG, AppLog.Level.INFO),
            AppLog.all.value.map(AppLog.Line::level),
        )
        assertTrue(AppLog.all.value.all { it.source == AppLog.Source.CORE })
    }

    @Test
    fun `a capped export keeps the header and the newest lines that fit`() {
        repeat(100) { AppLog.i("event number $it") }
        val full = AppLog.export("HEADER")
        assertTrue(full.startsWith("HEADER\n"))
        assertEquals(101, full.lines().count(String::isNotEmpty))

        val capped = AppLog.export("HEADER", maxChars = 500)
        assertTrue(capped.length <= 500)
        assertTrue(capped.startsWith("HEADER\n"))
        assertTrue(capped.trimEnd().endsWith("event number 99"))
        assertFalse("event number 0\n" in capped)
    }

    @Test
    fun `a crash is saved before the process dies and shown on the next start`() {
        val file = File(temp.root, "last-crash.txt")
        var passedOn: Throwable? = null
        Thread.setDefaultUncaughtExceptionHandler { _, error -> passedOn = error }

        AppLog.captureCrashes(file)
        val crash = IllegalArgumentException("bad profile")
        Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), crash)
        // The platform's handler still runs, so Android shows its dialog and ends the process.
        assertEquals(crash, passedOn)
        assertTrue(file.readText().contains("IllegalArgumentException: bad profile"))

        AppLog.clear()
        AppLog.captureCrashes(file)
        val shown = AppLog.all.value.single()
        assertEquals(AppLog.Level.ERROR, shown.level)
        assertTrue(shown.text.startsWith("The previous run crashed:"))
        assertTrue(shown.text.contains("bad profile"))
        assertFalse("the report is shown once", file.exists())
    }
}

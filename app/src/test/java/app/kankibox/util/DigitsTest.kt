package app.kankibox.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/**
 * The app shows ASCII digits in every language. Android formats `%d` with the locale's digits
 * (Persian ones in fa), so string resources may only take numbers as `%s`, and no resource may
 * spell a number in Persian or Arabic-Indic digits.
 */
class DigitsTest {
    /** Each xml file of the values folders, as `values-fa/strings.xml` with its lines. */
    private val resources: List<Pair<String, List<String>>> = File("src/main/res").listFiles { dir -> dir.name.startsWith("values") }.orEmpty()
        .flatMap { dir -> dir.listFiles { file -> file.extension == "xml" }.orEmpty().map { file -> "${dir.name}/${file.name}" to file.readLines() } }

    private fun linesWhere(test: (String) -> Boolean): List<String> =
        resources.flatMap { (name, lines) -> lines.mapIndexedNotNull { index, line -> if (test(line)) "$name:${index + 1}" else null } }

    @Test
    fun `resources read from the module`() {
        assertTrue("no values xml found from ${File(".").absolutePath}", resources.any { it.first.startsWith("values-fa/") })
    }

    @Test
    fun `no string formats a number with the locale's digits`() {
        val localized = Regex("%(\\d+\\$)?[-#+ 0,(]*\\d*(\\.\\d+)?[dfeg]")
        assertEquals(emptyList<String>(), linesWhere { localized.containsMatchIn(it) })
    }

    @Test
    fun `no resource spells digits in Persian or Arabic-Indic`() {
        assertEquals(emptyList<String>(), linesWhere { line -> line.any { c -> c in '\u06F0'..'\u06F9' || c in '\u0660'..'\u0669' } })
    }

    @Test
    fun `a typed Persian or Arabic number becomes ASCII`() {
        assertEquals("10808", "\u06F1\u06F0\u06F8\u06F0\u06F8".asciiDigits())
        assertEquals("1.1.1.1", "\u0661.\u0661.\u0661.\u0661".asciiDigits())
        assertEquals("port 443", "port 443".asciiDigits())
    }

    @Test
    fun `dates use ASCII digits and the Gregorian calendar in Persian`() {
        val default = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("fa-IR"))
            val millis = LocalDateTime.of(2026, 12, 19, 19, 1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            assertEquals("2026-12-19 19:01", formatDateTime(millis))
            assertEquals("2026-12-19", formatDate(millis))
            assertEquals("1.5 KB", formatBytes(1536))
        } finally {
            Locale.setDefault(default)
        }
    }
}

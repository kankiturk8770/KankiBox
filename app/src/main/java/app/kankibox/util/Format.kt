package app.kankibox.util

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Human sizes in binary units: 0 B, 1.5 KB, 12.3 MB… */
fun formatBytes(bytes: Long): String {
    if (bytes < UNIT) return "$bytes B"
    var value = bytes.toDouble()
    var unit = 0
    while (value >= UNIT && unit < UNITS.lastIndex) {
        value /= UNIT
        unit++
    }
    return String.format(Locale.US, if (value >= 100) "%.0f %s" else "%.1f %s", value, UNITS[unit])
}

fun formatSpeed(bytesPerSecond: Long): String = "${formatBytes(bytesPerSecond)}/s"

/** `h:mm:ss` or `mm:ss` from milliseconds. */
fun formatDuration(millis: Long): String {
    val total = (millis / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%02d:%02d", m, s)
}

/**
 * A moment as `2026-12-19 19:01` in the device's time zone. Dates and numbers always use ASCII
 * digits and the Gregorian calendar, whatever the language, so lists keep one rhythm.
 */
fun formatDateTime(epochMillis: Long): String = DATE_TIME.format(Instant.ofEpochMilli(epochMillis))

/** A day as `2026-12-19`, as [formatDateTime]. */
fun formatDate(epochMillis: Long): String = DATE.format(Instant.ofEpochMilli(epochMillis))

/** [this] with Persian and Arabic-Indic digits typed on a Persian keyboard turned into ASCII 0-9. */
fun String.asciiDigits(): String = map { c ->
    when (c) {
        in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
        in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
        else -> c
    }
}.joinToString("")

/** A two-letter country code's name in the user's language (`DE` → Germany / آلمان); other text as is. */
fun countryName(code: String): String {
    if (code.length != 2 || !code.all { it in 'A'..'Z' }) return code
    return Locale.Builder().setRegion(code).build().displayCountry.ifEmpty { code }
}

private val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US).withZone(ZoneId.systemDefault())
private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US).withZone(ZoneId.systemDefault())
private const val UNIT = 1024
private val UNITS = listOf("B", "KB", "MB", "GB", "TB")

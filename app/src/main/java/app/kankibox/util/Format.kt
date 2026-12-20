package app.kankibox.util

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

/** A two-letter country code's name in the user's language (`DE` → Germany / آلمان); other text as is. */
fun countryName(code: String): String {
    if (code.length != 2 || !code.all { it in 'A'..'Z' }) return code
    return Locale.Builder().setRegion(code).build().displayCountry.ifEmpty { code }
}

private const val UNIT = 1024
private val UNITS = listOf("B", "KB", "MB", "GB", "TB")

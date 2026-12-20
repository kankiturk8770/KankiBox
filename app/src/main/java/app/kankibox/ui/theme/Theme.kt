package app.kankibox.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

/** How the app picks light or dark. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * Colors with a meaning beyond Material's roles. Delays come in four tiers from the real delay
 * test (a full request through the server on a warm connection): up to 120 ms is fast, up to
 * 150 ms good, up to 400 ms usable, slower or failed is bad.
 */
@Immutable
data class KankiColors(
    val delayGood: Color,
    val delayFair: Color,
    val delayWarn: Color,
    val delayBad: Color,
    val protocol: Color,
    val connectOn: Color,
    val onConnectOn: Color,
    val connectOff: Color,
    val onConnectOff: Color,
    val connectBusy: Color,
    val warning: Color,
) {
    /** The tier color of a delay in milliseconds; zero or less is a failed test. */
    fun delay(ms: Int): Color = when {
        ms <= 0 -> delayBad
        ms <= FAST_MS -> delayGood
        ms <= GOOD_MS -> delayFair
        ms <= USABLE_MS -> delayWarn
        else -> delayBad
    }

    companion object {
        const val FAST_MS = 120
        const val GOOD_MS = 150
        const val USABLE_MS = 400
    }
}

private val Blue = Color(0xFF2F6BCF)
private val BlueLight = Color(0xFF8AB4F8)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1B1B1F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE4E4EA),
    onPrimaryContainer = Color(0xFF1B1B1F),
    secondary = Blue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDE7F8),
    onSecondaryContainer = Color(0xFF0D2A5C),
    tertiary = Blue,
    onTertiary = Color.White,
    background = Color.White,
    onBackground = Color(0xFF1B1B1F),
    surface = Color.White,
    onSurface = Color(0xFF1B1B1F),
    surfaceVariant = Color(0xFFE6E6EB),
    onSurfaceVariant = Color(0xFF5E5E66),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F7F9),
    surfaceContainer = Color(0xFFF2F2F5),
    surfaceContainerHigh = Color(0xFFECECF0),
    surfaceContainerHighest = Color(0xFFE6E6EB),
    outline = Color(0xFF8E8E96),
    outlineVariant = Color(0xFFDADADF),
    error = Color(0xFFC62828),
    onError = Color.White,
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFE3E3E8),
    onPrimary = Color(0xFF1C1B1F),
    primaryContainer = Color(0xFF3A3940),
    onPrimaryContainer = Color(0xFFE3E3E8),
    secondary = BlueLight,
    onSecondary = Color(0xFF0A2350),
    secondaryContainer = Color(0xFF1F3A68),
    onSecondaryContainer = Color(0xFFD6E3FF),
    tertiary = BlueLight,
    onTertiary = Color(0xFF0A2350),
    background = Color(0xFF1C1B1F),
    onBackground = Color(0xFFE6E1E5),
    surface = Color(0xFF1C1B1F),
    onSurface = Color(0xFFE6E1E5),
    surfaceVariant = Color(0xFF36353B),
    onSurfaceVariant = Color(0xFFB4B2BA),
    surfaceContainerLowest = Color(0xFF151418),
    surfaceContainerLow = Color(0xFF201F24),
    surfaceContainer = Color(0xFF242329),
    surfaceContainerHigh = Color(0xFF2B2A30),
    surfaceContainerHighest = Color(0xFF36353B),
    outline = Color(0xFF8E8C95),
    outlineVariant = Color(0xFF45444B),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF3B0907),
)

private val LightKanki = KankiColors(
    delayGood = Color(0xFF1E9E5A),
    delayFair = Color(0xFFC79A00),
    delayWarn = Color(0xFFE07A1F),
    delayBad = Color(0xFFD64545),
    protocol = Blue,
    connectOn = Color(0xFF2ECC71),
    onConnectOn = Color(0xFF0B0B0B),
    connectOff = Color(0xFFE5484D),
    onConnectOff = Color.White,
    connectBusy = Color(0xFFE0A21F),
    warning = Color(0xFFC79A00),
)

private val DarkKanki = KankiColors(
    delayGood = Color(0xFF4ADE80),
    delayFair = Color(0xFFFACC15),
    delayWarn = Color(0xFFFB923C),
    delayBad = Color(0xFFF87171),
    protocol = BlueLight,
    connectOn = Color(0xFF34D27B),
    onConnectOn = Color(0xFF0B0B0B),
    connectOff = Color(0xFFE5484D),
    onConnectOff = Color.White,
    connectBusy = Color(0xFFE0A21F),
    warning = Color(0xFFFACC15),
)

private val LocalKankiColors = staticCompositionLocalOf { LightKanki }

/** The app's semantic colors for the current light or dark theme. */
val MaterialTheme.kanki: KankiColors
    @Composable get() = LocalKankiColors.current

/** Tabular digits, so speeds and timers do not jump as they change. */
val Mono = TextStyle(fontFeatureSettings = "tnum")

@Composable
fun KankiTheme(dark: Boolean, content: @Composable () -> Unit) {
    val scheme: ColorScheme = if (dark) DarkColors else LightColors
    CompositionLocalProvider(LocalKankiColors provides if (dark) DarkKanki else LightKanki) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

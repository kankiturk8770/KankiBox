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

/** Colors with a meaning beyond Material's roles: delays, the protocol line, the connect button. */
@Immutable
data class KankiColors(
    val delayGood: Color,
    val delayFair: Color,
    val delayBad: Color,
    val protocol: Color,
    val connectOn: Color,
    val connectOff: Color,
    val warning: Color,
) {
    /** A delay in milliseconds as fast, usable or slow; zero or less is a failed test. */
    fun delay(ms: Int): Color = when {
        ms <= 0 -> delayBad
        ms < SLOW_MS -> delayGood
        ms < BAD_MS -> delayFair
        else -> delayBad
    }

    private companion object {
        const val SLOW_MS = 500
        const val BAD_MS = 1200
    }
}

private val Teal = Color(0xFF00897B)
private val TealLight = Color(0xFF4DD0C1)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1B1B1F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE4E4EA),
    onPrimaryContainer = Color(0xFF1B1B1F),
    secondary = Teal,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCDEDE8),
    onSecondaryContainer = Color(0xFF00201C),
    tertiary = Teal,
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
    secondary = TealLight,
    onSecondary = Color(0xFF00201C),
    secondaryContainer = Color(0xFF00504A),
    onSecondaryContainer = Color(0xFFB2F0E7),
    tertiary = TealLight,
    onTertiary = Color(0xFF00201C),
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
    delayGood = Color(0xFF009966),
    delayFair = Color(0xFFB7791F),
    delayBad = Color(0xFFE0115F),
    protocol = Teal,
    connectOn = Teal,
    connectOff = Color(0xFF8E8E96),
    warning = Color(0xFFB7791F),
)

private val DarkKanki = KankiColors(
    delayGood = Color(0xFF34D399),
    delayFair = Color(0xFFFBBF24),
    delayBad = Color(0xFFFF5C93),
    protocol = TealLight,
    connectOn = Teal,
    connectOff = Color(0xFF5E5D66),
    warning = Color(0xFFFBBF24),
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

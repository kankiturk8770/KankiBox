package app.kankibox.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** AMOLED palette: true black, frosted white glass, a cyan→violet accent. */
object Kanki {
    val Black = Color(0xFF000000)

    /** The raised base of sheets and dialogs, a step above the black backdrop. */
    val Surface = Color(0xFF090B10)
    val Glass = Color(0x0FFFFFFF)
    val GlassStrong = Color(0x1AFFFFFF)
    val GlassEdge = Color(0x1FFFFFFF)
    val Text = Color(0xFFF4F4F5)
    val TextDim = Color(0xFFA1A1AA)
    val TextFaint = Color(0xFF8B8B96)
    val Cyan = Color(0xFF22D3EE)
    val Violet = Color(0xFFA78BFA)
    val Green = Color(0xFF34D399)
    val Amber = Color(0xFFFBBF24)
    val Red = Color(0xFFF87171)
    val Accent = Brush.linearGradient(listOf(Cyan, Violet))
    val Live = Brush.linearGradient(listOf(Green, Cyan))
    val Edge = Brush.linearGradient(listOf(Color(0x33FFFFFF), Color(0x0AFFFFFF), Color(0x26FFFFFF)))

    /** Delay colors: fast, usable, slow, dead. */
    fun delayColor(ms: Int): Color = when {
        ms <= 0 -> Red
        ms < 300 -> Green
        ms < 800 -> Amber
        else -> Red
    }
}

private val colors = darkColorScheme(
    primary = Kanki.Cyan,
    onPrimary = Kanki.Black,
    secondary = Kanki.Violet,
    onSecondary = Kanki.Black,
    background = Kanki.Black,
    onBackground = Kanki.Text,
    surface = Kanki.Black,
    onSurface = Kanki.Text,
    surfaceVariant = Color(0xFF111114),
    onSurfaceVariant = Kanki.TextDim,
    surfaceContainer = Color(0xFF0C0C0F),
    surfaceContainerHigh = Color(0xFF141418),
    surfaceContainerHighest = Color(0xFF1B1B20),
    surfaceContainerLow = Color(0xFF08080A),
    outline = Kanki.GlassEdge,
    outlineVariant = Color(0x14FFFFFF),
    error = Kanki.Red,
    onError = Kanki.Black,
)

private val type = Typography().run {
    copy(
        headlineLarge = headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelSmall = labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp),
    )
}

val Mono = TextStyle(fontFeatureSettings = "tnum")

/**
 * Text and icons that name no color take [LocalContentColor]; without a Surface above them its
 * default is black, which made every such label unreadable on the black backdrop.
 */
@Composable
fun KankiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = type) {
        CompositionLocalProvider(LocalContentColor provides Kanki.Text, content = content)
    }
}

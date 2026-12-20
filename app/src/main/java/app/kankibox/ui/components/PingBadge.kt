package app.kankibox.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.kankibox.R
import app.kankibox.app.Delay
import app.kankibox.ui.theme.Mono
import app.kankibox.ui.theme.kanki
import java.util.Locale

/** The badge's number and unit: `128 ms` below a second, `1.4 s` above, in ASCII digits. */
fun delayFigure(ms: Int): Pair<String, Boolean> =
    if (ms < MS_PER_SECOND) ms.toString() to false else String.format(Locale.US, "%.1f", ms / MS_PER_SECOND.toDouble()) to true

private const val MS_PER_SECOND = 1000

/**
 * A delay in a small round badge colored by its tier: the number while it has one, a spinner
 * while testing, a cross when the server did not answer, and a bolt when it was never tested.
 * With [onClick] the badge tests again.
 */
@Composable
fun PingBadge(delay: Delay?, modifier: Modifier = Modifier, size: Dp = 42.dp, onClick: (() -> Unit)? = null) {
    val colors = MaterialTheme.kanki
    val tint: Color = when (delay) {
        null, Delay.Testing -> MaterialTheme.colorScheme.outline
        Delay.Timeout, Delay.Failed -> colors.delayBad
        is Delay.Ms -> colors.delay(delay.value)
    }
    val description = when (delay) {
        null -> stringResource(R.string.test)
        Delay.Testing -> stringResource(R.string.delay_testing)
        Delay.Timeout -> stringResource(R.string.delay_timeout)
        Delay.Failed -> stringResource(R.string.delay_failed)
        is Delay.Ms -> stringResource(R.string.ms, delay.value)
    }
    val testLabel = stringResource(R.string.test)
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(tint.copy(alpha = FILL_ALPHA))
            .border(1.5.dp, tint, CircleShape)
            .then(if (onClick != null && delay != Delay.Testing) Modifier.clickable(onClickLabel = testLabel, onClick = onClick) else Modifier)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        val glyph = size * GLYPH
        when (delay) {
            null -> Icon(Icons.Rounded.Bolt, null, Modifier.size(glyph), tint = tint)
            Delay.Testing -> CircularProgressIndicator(Modifier.size(glyph), color = tint, strokeWidth = 2.dp)
            Delay.Timeout, Delay.Failed -> Icon(Icons.Rounded.Close, null, Modifier.size(glyph), tint = tint)
            is Delay.Ms -> {
                val (figure, seconds) = delayFigure(delay.value)
                val number: TextUnit = (size.value * NUMBER).sp
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(figure, color = tint, fontSize = number, fontWeight = FontWeight.Bold, lineHeight = 1.em, style = Mono, maxLines = 1, textAlign = TextAlign.Center)
                    Text(
                        stringResource(if (seconds) R.string.unit_s else R.string.unit_ms),
                        color = tint,
                        fontSize = number * UNIT,
                        lineHeight = 1.em,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private const val FILL_ALPHA = 0.12f
private const val GLYPH = 0.45f
private const val NUMBER = 0.30f
private const val UNIT = 0.62f

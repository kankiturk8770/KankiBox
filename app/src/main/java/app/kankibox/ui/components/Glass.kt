package app.kankibox.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.kankibox.ui.theme.Kanki

val GlassShape = RoundedCornerShape(22.dp)

/** A frosted glass panel: translucent fill, a light gradient edge and a soft top sheen. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = GlassShape,
    highlight: Brush? = null,
    padding: Dp = 16.dp,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val clickable = if (onClick != null || onLongClick != null) {
        Modifier.combinedClickable(onClick = { onClick?.invoke() }, onLongClick = onLongClick)
    } else {
        Modifier
    }
    Column(
        modifier
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Kanki.GlassStrong, Kanki.Glass)))
            .border(1.dp, highlight ?: Kanki.Edge, shape)
            .then(clickable)
            .padding(padding),
        content = content,
    )
}

/** The black backdrop with two faint aurora glows that the glass sits on. */
@Composable
fun Backdrop(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier
            .fillMaxSize()
            .background(Kanki.Black)
            .drawBehind {
                drawCircle(
                    Brush.radialGradient(listOf(Kanki.Violet.copy(alpha = 0.16f), Color.Transparent), center = Offset(size.width * 0.9f, 0f), radius = size.width),
                    radius = size.width, center = Offset(size.width * 0.9f, 0f),
                )
                drawCircle(
                    Brush.radialGradient(listOf(Kanki.Cyan.copy(alpha = 0.10f), Color.Transparent), center = Offset(0f, size.height * 0.85f), radius = size.width),
                    radius = size.width, center = Offset(0f, size.height * 0.85f),
                )
            },
        content = content,
    )
}

/** A small pill label: protocol, transport, security, TCP/UDP. */
@Composable
fun Badge(text: String, color: Color = Kanki.TextDim, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelSmall,
        color = color,
        maxLines = 1,
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier.padding(start = 6.dp, top = 18.dp, bottom = 8.dp),
        style = MaterialTheme.typography.labelSmall,
        color = Kanki.TextFaint,
    )
}

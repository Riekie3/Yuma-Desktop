/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from designsystem/src/main/kotlin/moe/rukamori/archivetune/ui/component/MarqueeText.kt @ 525b6cf.
 * Desktop: text scrolls only while the mouse is over it (see [scrolling]), so an idle window
 * stays at ~0% CPU.
 */
package app.yumadesktop.ui.yds

import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.basicMarquee
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * One line of text. When it does not fit and [scrolling] is true, it scrolls sideways with
 * faded ends; otherwise it ends in "…". Never scrolls with animations off.
 */
@Composable
fun MarqueeText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    scrolling: Boolean = true,
) {
    var overflows by remember(text) { mutableStateOf(false) }
    val move = overflows && scrolling && !LocalDisableAnimations.current
    val marquee =
        if (move) {
            Modifier
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithCache {
                    val leftPx = 4.dp.toPx()
                    val rightPx = 24.dp.toPx()
                    val left = Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, leftPx)
                    val right = Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - rightPx, size.width)
                    val fits = size.width > leftPx + rightPx
                    onDrawWithContent {
                        drawContent()
                        if (fits) {
                            drawRect(brush = left, blendMode = BlendMode.DstIn)
                            drawRect(brush = right, blendMode = BlendMode.DstIn)
                        }
                    }
                }.basicMarquee(
                    iterations = Int.MAX_VALUE,
                    initialDelayMillis = 600,
                    spacing = MarqueeSpacing(32.dp),
                    velocity = 30.dp,
                )
        } else {
            Modifier
        }
    Text(
        text = text,
        modifier = modifier.then(marquee),
        style = style,
        color = color,
        maxLines = 1,
        overflow = if (move) TextOverflow.Clip else TextOverflow.Ellipsis,
        onTextLayout = { if (it.hasVisualOverflow) overflows = true },
    )
}

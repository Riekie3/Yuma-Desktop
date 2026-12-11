/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.yumadesktop.ui.yds.LocalDisableBlur

/*
 * The window's glass look: soft light in the song's colours behind everything, and see-through
 * panels with a bright edge on top. The light is a still picture drawn once per size and colour,
 * so there is nothing to blur and nothing that moves: it costs next to nothing.
 */

/** The space between the window's panels, and between them and its edge. */
val PanelGap = 8.dp

val PanelShape = RoundedCornerShape(18.dp)

/** How much smaller than the window the glow is painted. */
private const val GlowShrink = 8f

private val ColorScheme.isDarkLook: Boolean get() = surface.luminance() < 0.5f

/** The colour behind the panels: darker than them in the dark look, greyer in the light one. */
val ColorScheme.windowBase: Color
    get() = if (isDarkLook) lerp(surface, Color.Black, 0.55f) else surfaceContainer

/** No glass on pure black (it must stay black), nor when blur effects are switched off. */
@Composable
private fun glassLook(): Boolean = !LocalDisableBlur.current && MaterialTheme.colorScheme.surface != Color.Black

/** The soft light behind the panels. */
@Composable
fun Modifier.windowGlow(): Modifier {
    if (!glassLook()) return this
    val colors = MaterialTheme.colorScheme
    val strength = if (colors.isDarkLook) 1f else 0.85f
    return drawWithCache {
        // Painted once, small, and then only stretched: soft light looks the same, and a redraw
        // (a spinner, the seek bar) does not work out three big gradients each time.
        val picture =
            ImageBitmap(
                (size.width / GlowShrink).toInt().coerceAtLeast(1),
                (size.height / GlowShrink).toInt().coerceAtLeast(1),
            )
        val small = Size(picture.width.toFloat(), picture.height.toFloat())

        fun light(
            color: Color,
            alpha: Float,
            x: Float,
            y: Float,
            reach: Float,
        ) = Brush.radialGradient(
            listOf(color.copy(alpha = alpha * strength), color.copy(alpha = 0f)),
            center = Offset(small.width * x, small.height * y),
            radius = small.maxDimension * reach,
        )

        CanvasDrawScope().draw(this, layoutDirection, Canvas(picture), small) {
            drawRect(light(colors.primary, 0.68f, x = 0.05f, y = 0f, reach = 0.55f))
            drawRect(light(colors.tertiary, 0.62f, x = 1f, y = 0.25f, reach = 0.55f))
            drawRect(light(colors.primary, 0.52f, x = 0.55f, y = 1.1f, reach = 0.50f))
        }
        val whole = IntSize(size.width.toInt(), size.height.toInt())
        onDrawBehind { drawImage(picture, dstSize = whole, filterQuality = FilterQuality.Low) }
    }
}

/** Rounds a part of the window into a pane of glass (a plain panel when the glass is off). */
@Composable
fun Modifier.panel(): Modifier {
    val colors = MaterialTheme.colorScheme
    if (!glassLook()) {
        return clip(PanelShape)
            .background(colors.surface)
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.45f), PanelShape)
    }
    val dark = colors.isDarkLook
    // The edge catches the light at the top left, fades away and catches a little again.
    val edge =
        if (dark) {
            Brush.linearGradient(
                listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.05f), Color.White.copy(alpha = 0.12f)),
            )
        } else {
            Brush.linearGradient(listOf(Color.White, Color.Black.copy(alpha = 0.07f), Color.White))
        }
    val sheen =
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (dark) 0.06f else 0.35f),
            0.3f to Color.Transparent,
        )
    return clip(PanelShape)
        .background(SolidColor(colors.surface.copy(alpha = if (dark) 0.54f else 0.55f)))
        // Only over the strip where it shows.
        .drawBehind { drawRect(sheen, size = Size(size.width, size.height * 0.3f)) }
        .border(1.dp, edge, PanelShape)
}

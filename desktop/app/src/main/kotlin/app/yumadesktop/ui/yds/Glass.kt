/*
 * YumaPlayer (2026) | Original work by MuwMix
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from designsystem/src/main/kotlin/moe/rukamori/archivetune/ui/theme/YumaModifiers.kt
 * and the blur set-up of ui/component/FloatingNavigationToolbar.kt @ 525b6cf.
 */
@file:OptIn(dev.chrisbanes.haze.ExperimentalHazeApi::class)

package app.yumadesktop.ui.yds

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yumadesktop.ui.theme.LocalYumaColors
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur

/** Where a card sits in a stack of cards, which decides how bright its edges are. */
enum class YumaSegmentPosition { Single, First, Middle, Last }

fun yumaSegmentPosition(
    index: Int,
    count: Int,
): YumaSegmentPosition =
    when {
        count <= 1 -> YumaSegmentPosition.Single
        index == 0 -> YumaSegmentPosition.First
        index == count - 1 -> YumaSegmentPosition.Last
        else -> YumaSegmentPosition.Middle
    }

fun yumaSegmentAlphas(position: YumaSegmentPosition): Pair<Float, Float> =
    when (position) {
        YumaSegmentPosition.Single -> 0.20f to 0.04f
        YumaSegmentPosition.First -> 0.20f to 0.08f
        YumaSegmentPosition.Middle -> 0.08f to 0.08f
        YumaSegmentPosition.Last -> 0.08f to 0.04f
    }

/** Glass without blurring: a tint, a light top edge and a dark bottom edge. */
@Immutable
data class PseudoBlur(
    val backgroundColor: Color,
    val borderColor: Color = Color.White,
    val shadowColor: Color = Color.Black,
    val strokeWidth: Dp = YdsDimens.GlassBorderThickness,
    val topAlpha: Float = 0.20f,
    val bottomAlpha: Float = 0.08f,
) {
    companion object {
        @Composable
        fun default(position: YumaSegmentPosition = YumaSegmentPosition.Single): PseudoBlur {
            val (top, bottom) = yumaSegmentAlphas(position)
            return PseudoBlur(
                backgroundColor = LocalYumaColors.current.glassBackground,
                borderColor = LocalYumaColors.current.glassBorder,
                topAlpha = top,
                bottomAlpha = bottom,
            )
        }
    }
}

fun Modifier.glassStroke(
    shape: Shape,
    strokeWidth: Dp = YdsDimens.GlassBorderThickness,
    topAlpha: Float = 0.20f,
    bottomAlpha: Float = 0.08f,
    topColor: Color = Color.White,
    bottomColor: Color = Color.Black,
): Modifier =
    border(
        width = strokeWidth,
        brush = Brush.verticalGradient(0f to topColor.copy(alpha = topAlpha), 1f to bottomColor.copy(alpha = bottomAlpha)),
        shape = shape,
    )

/** The thin light edge every cover gets. */
fun Modifier.coverBorder(
    shape: Shape,
    strokeWidth: Dp = YdsDimens.CoverBorderThickness,
    alpha: Float = YdsDimens.CoverBorderAlpha,
): Modifier = border(width = strokeWidth, color = Color.White.copy(alpha = alpha), shape = shape)

@Composable
fun Modifier.pseudoGlass(
    shape: Shape = RoundedCornerShape(YdsDimens.GlassCornerRadius),
    pseudoBlur: PseudoBlur = PseudoBlur.default(),
): Modifier {
    val highlight =
        remember {
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.06f),
                0.4f to Color.Transparent,
                1f to Color.Black.copy(alpha = 0.04f),
            )
        }
    return clip(shape)
        .background(pseudoBlur.backgroundColor, shape)
        .background(highlight, shape)
        .glassStroke(
            shape = shape,
            strokeWidth = pseudoBlur.strokeWidth,
            topAlpha = pseudoBlur.topAlpha,
            bottomAlpha = pseudoBlur.bottomAlpha,
            topColor = pseudoBlur.borderColor,
            bottomColor = pseudoBlur.shadowColor,
        )
}

/** A glass card; in a stack, give each its [position]. */
@Composable
fun Modifier.yumaGlassCard(
    shape: Shape = RoundedCornerShape(YdsDimens.GlassCornerRadius),
    position: YumaSegmentPosition = YumaSegmentPosition.Single,
): Modifier = pseudoGlass(shape, PseudoBlur.default(position))

/**
 * Real glass: blurs what [source] (marked with `Modifier.hazeSource`) draws behind this panel.
 * With blur turned off, or no source, it is a solid panel of the same colour.
 */
@Composable
fun Modifier.glassPanel(
    source: HazeState?,
    shape: Shape = RoundedCornerShape(YdsDimens.GlassCornerRadius),
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
): Modifier {
    val radius = LocalBlurRadius.current
    val clipped = clip(shape)
    if (source == null || LocalDisableBlur.current) {
        return clipped.background(color).glassStroke(shape)
    }
    val tint = color.copy(alpha = YdsDimens.HazeTintAlpha)
    val style =
        remember(color, radius) {
            val tintEffect = HazeColorEffect.tint(tint)
            HazeBlurStyle {
                blurEnabled(true)
                backgroundColor(color)
                colorEffects(listOf(tintEffect))
                fallbackColorEffect(tintEffect)
                blurRadius(radius.dp)
                noiseFactor(YdsDimens.HazeNoiseFactor)
            }
        }
    return clipped.hazeBlur(input = HazeInput.Sources(source), style = style).glassStroke(shape)
}

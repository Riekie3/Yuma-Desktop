/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from designsystem/src/main/kotlin/moe/rukamori/archivetune/ui/theme/YumaModifiers.kt
 * (clicks), ui/theme/ModifierExt.kt (shadows) and ui/component/FadingEdge.kt @ 525b6cf.
 * Desktop: the hand pointer and a hover state replace haptics and long press.
 */
package app.yumadesktop.ui.yds

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yumadesktop.ui.theme.LocalYumaColors

/** A click that shrinks a little while held, with a hand pointer. */
@Composable
fun Modifier.yumaClickable(
    enabled: Boolean = true,
    pressedScale: Float = YdsAnimations.PressScale,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pointer = if (enabled) pointerHoverIcon(PointerIcon.Hand) else this
    if (LocalDisableAnimations.current || !enabled) {
        return pointer.clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick)
    }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = if (pressed) tween(60, easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)) else YdsAnimations.pressSpring(),
        label = "yumaClickScale",
    )
    return pointer
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }.clickable(interactionSource = source, indication = null, enabled = true, onClick = onClick)
}

/** A soft tint while the mouse is over the item. */
@Composable
fun Modifier.hoverHighlight(source: MutableInteractionSource = remember { MutableInteractionSource() }): Modifier {
    val hovered by source.collectIsHoveredAsState()
    val color = LocalYumaColors.current.rippleColor
    return hoverable(source).background(if (hovered) color.copy(alpha = color.alpha / 2) else Color.Transparent)
}

/** A round shadow behind an icon drawn straight onto artwork. */
fun Modifier.transparentIconShadow(
    alpha: Float = 0.35f,
    shadowRadius: Dp = 24.dp,
): Modifier =
    drawBehind {
        val radius = shadowRadius.toPx()
        drawCircle(
            brush = Brush.radialGradient(listOf(Color.Black.copy(alpha = alpha), Color.Transparent), center, radius),
            radius = radius,
            center = center,
        )
    }

/** A shadow that falls downwards from a long thin element such as the seek bar. */
fun Modifier.transparentLineShadow(
    alpha: Float = 0.25f,
    shadowHeight: Dp = 12.dp,
): Modifier =
    drawBehind {
        val height = shadowHeight.toPx()
        drawRect(
            brush =
                Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = alpha), Color.Transparent),
                    startY = size.height / 2,
                    endY = size.height / 2 + height,
                ),
            topLeft = Offset(0f, size.height / 2),
            size = Size(size.width, height),
        )
    }

/** Keeps white text readable on light covers. */
val SoftTextShadow = Shadow(color = Color.Black.copy(alpha = 0.3f), offset = Offset(0f, 2f), blurRadius = 5f)

/** Fades the left and right ends of a sideways list where there is more to scroll to. */
fun Modifier.horizontalFadingEdge(
    scrollState: ScrollState,
    length: Dp = 20.dp,
): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val fade = length.toPx()
            val max = scrollState.maxValue.toFloat()
            if (max <= 0f || fade <= 0f) return@drawWithContent
            val position = scrollState.value.toFloat()
            val left = (position / fade).coerceIn(0f, 1f)
            if (left > 0f) {
                drawRect(
                    brush = Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 1f - left), Color.Black), 0f, fade),
                    blendMode = BlendMode.DstIn,
                )
            }
            val right = ((max - position) / fade).coerceIn(0f, 1f)
            if (right > 0f) {
                drawRect(
                    brush =
                        Brush.horizontalGradient(
                            listOf(Color.Black, Color.Black.copy(alpha = 1f - right)),
                            startX = size.width - fade,
                            endX = size.width,
                        ),
                    blendMode = BlendMode.DstIn,
                )
            }
        }

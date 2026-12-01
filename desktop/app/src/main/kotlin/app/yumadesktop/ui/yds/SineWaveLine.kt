/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from designsystem/src/main/kotlin/moe/rukamori/archivetune/ui/component/SineWaveLine.kt @ 525b6cf.
 */
package app.yumadesktop.ui.yds

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/** A wavy line; it travels while [animate] is true and animations are on. */
@Composable
fun SineWaveLine(
    modifier: Modifier = Modifier,
    color: Color = Color.Black,
    strokeWidth: Dp = 2.dp,
    amplitude: Dp = 4.dp,
    waves: Float = 6f,
    animate: Boolean = false,
    durationMillis: Int = 2000,
) {
    val full = 2f * PI.toFloat()
    val phase =
        if (animate && !LocalDisableAnimations.current) {
            val transition = rememberInfiniteTransition(label = "wave")
            val moving by transition.animateFloat(
                initialValue = 0f,
                targetValue = full,
                animationSpec = infiniteRepeatable(tween(durationMillis, easing = LinearEasing), RepeatMode.Restart),
                label = "wavePhase",
            )
            moving
        } else {
            0f
        }
    Canvas(modifier) {
        val width = size.width
        if (width <= 0f) return@Canvas
        val middle = size.height / 2f
        val height = amplitude.toPx()
        val samples = 400
        val step = width / (samples - 1)
        val path =
            Path().apply {
                moveTo(0f, middle + height * sin(phase))
                for (i in 1 until samples) {
                    val x = i * step
                    lineTo(x, middle + height * sin(x / width * full * waves + phase))
                }
            }
        drawPath(path, color, style = Stroke(strokeWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from designsystem/src/main/kotlin/moe/rukamori/archivetune/ui/component/shimmer/ @ 525b6cf.
 * The moving light is drawn here: upstream's shimmer library does not work with this Compose.
 */
package app.yumadesktop.ui.yds

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.random.Random

/** A band of light that crosses the content again and again (800 ms, then a 250 ms rest). */
@Composable
private fun Modifier.sweepingLight(): Modifier {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(800, delayMillis = 250, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmerProgress",
    )
    return graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
        drawContent()
        // Read while drawing, so each step redraws without recomposing.
        val start = size.width * (2f * progress - 1f)
        drawRect(
            brush =
                Brush.horizontalGradient(
                    listOf(
                        Color.Black.copy(alpha = 0.25f),
                        Color.Black.copy(alpha = 0.50f),
                        Color.Black.copy(alpha = 0.25f),
                    ),
                    startX = start,
                    endX = start + size.width,
                ),
            blendMode = BlendMode.DstIn,
        )
    }
}

/**
 * Grey shapes standing in for content that is still loading, with a light sweeping across them
 * (still and faint when animations are off).
 */
@Composable
fun ShimmerHost(
    modifier: Modifier = Modifier,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    val light = if (LocalDisableAnimations.current) Modifier.graphicsLayer(alpha = 0.25f) else Modifier.sweepingLight()
    Column(
        horizontalAlignment = horizontalAlignment,
        verticalArrangement = verticalArrangement,
        modifier =
            modifier
                .testTag("loading")
                // The lower rows fade out.
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithContent {
                    drawContent()
                    drawRect(
                        brush = Brush.verticalGradient(listOf(Color.Black, Color.Transparent)),
                        blendMode = BlendMode.DstIn,
                    )
                }.then(light),
        content = content,
    )
}

@Composable
fun TextPlaceholder(
    modifier: Modifier = Modifier,
    height: Dp = 12.dp,
) {
    Box(
        modifier
            .padding(vertical = 4.dp)
            .height(height)
            .fillMaxWidth(remember { 0.25f + Random.nextFloat() * 0.5f })
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.onSurface),
    )
}

@Composable
fun ListItemPlaceholder(
    modifier: Modifier = Modifier,
    thumbnailShape: Shape = RoundedCornerShape(YdsDimens.ThumbnailCornerRadius),
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.height(YdsDimens.ListItemHeight).padding(horizontal = 8.dp),
    ) {
        Spacer(
            Modifier
                .padding(8.dp)
                .size(YdsDimens.ListThumbnailSize)
                .clip(thumbnailShape)
                .background(MaterialTheme.colorScheme.onSurface),
        )
        Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
            TextPlaceholder()
            TextPlaceholder()
        }
    }
}

@Composable
fun GridItemPlaceholder(
    modifier: Modifier = Modifier,
    thumbnailShape: Shape = RoundedCornerShape(YdsDimens.GridThumbnailCornerRadius),
) {
    Column(modifier.padding(8.dp).width(YdsDimens.GridThumbnailHeight)) {
        Spacer(
            Modifier
                .height(YdsDimens.GridThumbnailHeight)
                .aspectRatio(1f)
                .clip(thumbnailShape)
                .background(MaterialTheme.colorScheme.onSurface),
        )
        Spacer(Modifier.height(6.dp))
        TextPlaceholder()
        TextPlaceholder()
    }
}

@Composable
fun ButtonPlaceholder(modifier: Modifier = Modifier) {
    Spacer(
        modifier
            .height(ButtonDefaults.MinHeight)
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.onSurface),
    )
}

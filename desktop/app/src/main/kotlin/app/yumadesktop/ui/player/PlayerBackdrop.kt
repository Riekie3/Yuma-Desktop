/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.player

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import app.yumadesktop.ui.yds.ArtworkColors
import app.yumadesktop.ui.yds.LocalBlurRadius
import app.yumadesktop.ui.yds.LocalDisableBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface

private val Night = Color(0xFF0B0B0F)

/** The blur setting is in screen points; the small copy of the cover is stretched about this much. */
private const val BlurScale = 6f

/** How much the picture is darkened, so that white text stays readable on a light cover. */
private const val ScrimAlpha = 0.6f

private sealed interface Backdrop {
    data class Picture(
        val image: ImageBitmap,
    ) : Backdrop

    data class Colors(
        val colors: List<Color>,
    ) : Backdrop
}

/**
 * Behind the full player: the cover, blurred. With "Disable blur" on, a gradient of its colours.
 * The blur is worked out once per song on a small copy, so drawing it costs almost nothing.
 */
@Composable
internal fun PlayerBackdrop(url: String?) {
    val disableBlur = LocalDisableBlur.current
    val radius = LocalBlurRadius.current
    // The last cover stays until the next one is read, so a song change does not flash.
    val backdrop by produceState<Backdrop?>(null, url, disableBlur, radius) {
        val cover = if (url.isNullOrBlank()) null else ArtworkColors.load(url)
        value =
            withContext(Dispatchers.Default) {
                cover?.let {
                    if (disableBlur) Backdrop.Colors(ArtworkColors.gradient(it)) else Backdrop.Picture(blurred(it, radius / BlurScale))
                }
            }
    }

    Box(Modifier.fillMaxSize().background(Night)) {
        when (val shown = backdrop) {
            is Backdrop.Picture -> {
                Image(
                    shown.image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Medium,
                    modifier = Modifier.fillMaxSize().testTag("backdrop-blur"),
                )
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = ScrimAlpha)))
            }
            is Backdrop.Colors -> {
                val top = lerp(shown.colors.first(), Night, 0.45f)
                val middle = lerp(shown.colors.getOrElse(1) { shown.colors.first() }, Night, 0.7f)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(top, middle, Night))).testTag("backdrop-colors"))
            }
            null -> Unit
        }
    }
}

/** A copy of [image] blurred by [sigma] pixels. */
internal fun blurred(
    image: ImageBitmap,
    sigma: Float,
): ImageBitmap {
    val surface = Surface.makeRasterN32Premul(image.width, image.height)
    try {
        Paint().use { paint ->
            ImageFilter.makeBlur(sigma, sigma, FilterTileMode.CLAMP).use { blur ->
                paint.imageFilter = blur
                SkiaImage.makeFromBitmap(image.asSkiaBitmap()).use { surface.canvas.drawImage(it, 0f, 0f, paint) }
            }
        }
        return surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
    } finally {
        surface.close()
    }
}

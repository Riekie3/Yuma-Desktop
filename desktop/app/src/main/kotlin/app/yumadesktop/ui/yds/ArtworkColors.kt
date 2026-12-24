/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from designsystem/src/main/kotlin/moe/rukamori/archivetune/ui/theme/PlayerColorExtractor.kt
 * and the extractThemeColor function of ui/theme/Theme.kt @ 525b6cf. Android's Palette is
 * replaced by kmpalette (the same algorithm), its HSV helpers by [colorToHsv]/[hsvToColor].
 */
package app.yumadesktop.ui.yds

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toArgb
import app.yumadesktop.platform.Log
import app.yumadesktop.ui.images.resizeThumbnail
import app.yumadesktop.ui.theme.DefaultThemeColor
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.kmpalette.palette.graphics.Palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.core.common.math.calculateColorWeight
import moe.rukamori.archivetune.core.common.math.calculateGreyStops
import moe.rukamori.archivetune.core.common.math.calculateSaturationFactor
import moe.rukamori.archivetune.core.common.math.enhanceColorVividness
import moe.rukamori.archivetune.core.common.math.hueShift
import moe.rukamori.archivetune.core.common.math.isGreyscaleImage
import moe.rukamori.archivetune.core.common.math.isNearGray
import moe.rukamori.archivetune.core.common.math.isSimilarColor
import moe.rukamori.archivetune.core.common.math.tuneColorForMesh

/** Side of the small copy of a cover that colours are read from. */
private const val SAMPLE_SIZE = 128

/** [hue 0..360, saturation 0..1, value 0..1], as Android's `colorToHSV`. */
internal fun colorToHsv(argb: Int): FloatArray {
    val hsb = java.awt.Color.RGBtoHSB((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF, null)
    return floatArrayOf(hsb[0] * 360f, hsb[1], hsb[2])
}

internal fun hsvToColor(hsv: FloatArray): Color = Color(java.awt.Color.HSBtoRGB(hsv[0] / 360f, hsv[1], hsv[2]))

private fun Int.opaqueColor(): Color = Color(this or 0xFF000000.toInt())

object ArtworkColors {
    private const val GRADIENT_COLORS = 6
    private val hueTargets = listOf(25f, -25f, 55f, -55f, 120f, -120f, 180f, 150f, -150f)
    private val valueTargets = floatArrayOf(0.82f, 0.74f, 0.68f, 0.6f, 0.86f, 0.7f)

    /** The colour the app theme is built from: the cover's liveliest one. */
    fun themeColor(image: ImageBitmap): Color {
        val palette = Palette.from(image).maximumColorCount(16).generate()
        val swatch =
            palette.vibrantSwatch
                ?: palette.dominantSwatch
                ?: palette.mutedSwatch
                ?: palette.lightVibrantSwatch
                ?: palette.darkVibrantSwatch
                ?: palette.lightMutedSwatch
                ?: palette.darkMutedSwatch
        return swatch?.rgb?.opaqueColor() ?: DefaultThemeColor
    }

    /** Six colours for a backdrop behind the player (greys for a black-and-white cover). */
    fun gradient(
        image: ImageBitmap,
        fallback: Color = DefaultThemeColor,
    ): List<Color> {
        val palette = Palette.from(image).maximumColorCount(32).generate()
        val swatches =
            listOfNotNull(
                palette.vibrantSwatch,
                palette.lightVibrantSwatch,
                palette.darkVibrantSwatch,
                palette.dominantSwatch,
                palette.mutedSwatch,
                palette.darkMutedSwatch,
                palette.lightMutedSwatch,
            ).distinctBy { it.rgb }

        val colors = mutableListOf<Color>()
        for (swatch in swatches.sortedByDescending { calculateColorWeight(colorToHsv(it.rgb), it.population) }) {
            val color = swatch.rgb.opaqueColor()
            if (!similarToAny(color, colors)) {
                val hsv = colorToHsv(color.toArgb())
                enhanceColorVividness(hsv, calculateSaturationFactor(hsv[1]))
                colors.add(hsvToColor(hsv))
            }
            if (colors.size >= GRADIENT_COLORS) break
        }

        val population = swatches.sumOf { it.population }.coerceAtLeast(1)
        val saturation =
            swatches.sumOf { (colorToHsv(it.rgb)[1] * it.population).toDouble() }.toFloat() / population
        val dominant = colors.firstOrNull() ?: fallback
        if (isGreyscaleImage(saturation, isNearGray(colorToHsv(dominant.toArgb())))) {
            val brightness = swatches.maxByOrNull { it.population }?.let { colorToHsv(it.rgb)[2] } ?: 0.10f
            return calculateGreyStops(brightness).map { hsvToColor(floatArrayOf(0f, 0f, it)) }
        }

        val bases = (colors + dominant).distinct()
        var attempt = 0
        while (colors.size < GRADIENT_COLORS && attempt <= 40) {
            val hsv = colorToHsv(bases[attempt % bases.size].toArgb())
            hueShift(hsv, hueTargets[attempt % hueTargets.size])
            tuneColorForMesh(hsv, 0.62f, 1.08f, valueTargets[colors.size % valueTargets.size], 0.38f, 0.9f)
            val derived = hsvToColor(hsv)
            if (!similarToAny(derived, colors)) colors.add(derived)
            attempt++
        }
        return colors.ifEmpty { listOf(fallback) }
    }

    private fun similarToAny(
        color: Color,
        others: List<Color>,
    ): Boolean {
        val argb = color.toArgb()
        val hsv = colorToHsv(argb)
        return others.any { isSimilarColor(hsv, colorToHsv(it.toArgb()), argb, it.toArgb()) }
    }

    /** The cover at [url] through the app's image cache (small copy), or null if it can't be read. */
    suspend fun load(url: String): ImageBitmap? =
        withContext(Dispatchers.IO) {
            try {
                val request =
                    ImageRequest
                        .Builder(PlatformContext.INSTANCE)
                        .data(resizeThumbnail(url, SAMPLE_SIZE))
                        .size(SAMPLE_SIZE)
                        .build()
                val result = SingletonImageLoader.get(PlatformContext.INSTANCE).execute(request)
                (result as? SuccessResult)?.image?.toBitmap()?.asComposeImageBitmap()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("colors", "Could not read a cover's colours", e)
                null
            }
        }
}

/**
 * The theme colour of the cover at [url]; [fallback] while there is none. The previous colour
 * stays until the next cover is read, so the app does not flash between songs.
 * [prepare] gets the new colour first, off the UI thread.
 */
@Composable
fun artworkThemeColor(
    url: String?,
    fallback: Color = DefaultThemeColor,
    prepare: (Color) -> Unit = {},
): Color {
    val color by produceState(fallback, url) {
        if (url.isNullOrBlank()) {
            value = fallback
            return@produceState
        }
        val image = ArtworkColors.load(url) ?: return@produceState
        value = withContext(Dispatchers.Default) { ArtworkColors.themeColor(image).also(prepare) }
    }
    return color
}

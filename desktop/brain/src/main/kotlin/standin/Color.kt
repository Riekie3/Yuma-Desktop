/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// Stands in for Compose's colour, so that the theme files of :app compile without Compose. The
// brain only works colours out and sends them to the window. ThemeColorsTest holds the results
// against what the old app gives.
package androidx.compose.ui.graphics

/** One sRGB colour as `0xAARRGGBB`. */
@JvmInline
value class Color(
    val argb: Int,
) {
    constructor(argb: Long) : this(argb.toInt())

    /** As Compose does it: the new alpha rounded to one of 256 steps. */
    fun copy(alpha: Float): Color = Color((argb and 0x00FFFFFF) or ((alpha * 255f + 0.5f).toInt() shl 24))

    companion object {
        val Black = Color(0xFF000000)
        val White = Color(0xFFFFFFFF)
    }
}

fun Color.toArgb(): Int = argb

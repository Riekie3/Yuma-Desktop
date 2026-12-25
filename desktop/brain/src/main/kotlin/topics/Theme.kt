/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The "theme" topic: every colour by the name its Kotlin property has, worked out by the old
// app's own files (ui/theme/ColorScheme.kt and YumaColors.kt).
package app.yumadesktop.brain.topics

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.yumadesktop.brain.ThemeValue
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.ui.theme.DefaultThemeColor
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.ui.theme.darkYumaColorScheme
import app.yumadesktop.ui.theme.lightYumaColorScheme
import app.yumadesktop.ui.theme.yumaColorScheme

private fun Color.hex(): String = "#%08X".format(toArgb())

/** `#AARRGGBB` or `#RRGGBB` as a colour; null for anything else. */
internal fun parseColor(text: String): Int? {
    val digits = text.removePrefix("#")
    if (!text.startsWith("#") || digits.length !in listOf(6, 8) || digits.any { it.digitToIntOrNull(16) == null }) return null
    return digits.toLong(16).toInt() or if (digits.length == 6) 0xFF000000.toInt() else 0
}

/** The 48 colours of Material3 and the 6 extra ones, for one look. */
internal fun colorsOf(
    dark: Boolean,
    pureBlack: Boolean,
    seed: Color,
): Map<String, String> {
    val s = yumaColorScheme(dark, pureBlack, seed)
    val y = if (dark) darkYumaColorScheme(s) else lightYumaColorScheme(s)
    return linkedMapOf(
        "primary" to s.primary.hex(),
        "onPrimary" to s.onPrimary.hex(),
        "primaryContainer" to s.primaryContainer.hex(),
        "onPrimaryContainer" to s.onPrimaryContainer.hex(),
        "inversePrimary" to s.inversePrimary.hex(),
        "secondary" to s.secondary.hex(),
        "onSecondary" to s.onSecondary.hex(),
        "secondaryContainer" to s.secondaryContainer.hex(),
        "onSecondaryContainer" to s.onSecondaryContainer.hex(),
        "tertiary" to s.tertiary.hex(),
        "onTertiary" to s.onTertiary.hex(),
        "tertiaryContainer" to s.tertiaryContainer.hex(),
        "onTertiaryContainer" to s.onTertiaryContainer.hex(),
        "background" to s.background.hex(),
        "onBackground" to s.onBackground.hex(),
        "surface" to s.surface.hex(),
        "onSurface" to s.onSurface.hex(),
        "surfaceVariant" to s.surfaceVariant.hex(),
        "onSurfaceVariant" to s.onSurfaceVariant.hex(),
        "surfaceTint" to s.surfaceTint.hex(),
        "inverseSurface" to s.inverseSurface.hex(),
        "inverseOnSurface" to s.inverseOnSurface.hex(),
        "error" to s.error.hex(),
        "onError" to s.onError.hex(),
        "errorContainer" to s.errorContainer.hex(),
        "onErrorContainer" to s.onErrorContainer.hex(),
        "outline" to s.outline.hex(),
        "outlineVariant" to s.outlineVariant.hex(),
        "scrim" to s.scrim.hex(),
        "surfaceBright" to s.surfaceBright.hex(),
        "surfaceDim" to s.surfaceDim.hex(),
        "surfaceContainer" to s.surfaceContainer.hex(),
        "surfaceContainerHigh" to s.surfaceContainerHigh.hex(),
        "surfaceContainerHighest" to s.surfaceContainerHighest.hex(),
        "surfaceContainerLow" to s.surfaceContainerLow.hex(),
        "surfaceContainerLowest" to s.surfaceContainerLowest.hex(),
        "primaryFixed" to s.primaryFixed.hex(),
        "primaryFixedDim" to s.primaryFixedDim.hex(),
        "onPrimaryFixed" to s.onPrimaryFixed.hex(),
        "onPrimaryFixedVariant" to s.onPrimaryFixedVariant.hex(),
        "secondaryFixed" to s.secondaryFixed.hex(),
        "secondaryFixedDim" to s.secondaryFixedDim.hex(),
        "onSecondaryFixed" to s.onSecondaryFixed.hex(),
        "onSecondaryFixedVariant" to s.onSecondaryFixedVariant.hex(),
        "tertiaryFixed" to s.tertiaryFixed.hex(),
        "tertiaryFixedDim" to s.tertiaryFixedDim.hex(),
        "onTertiaryFixed" to s.onTertiaryFixed.hex(),
        "onTertiaryFixedVariant" to s.onTertiaryFixedVariant.hex(),
        "glassBackground" to y.glassBackground.hex(),
        "glassBorder" to y.glassBorder.hex(),
        "cardBackgroundOpaque" to y.cardBackgroundOpaque.hex(),
        "textPrimary" to y.textPrimary.hex(),
        "textSecondary" to y.textSecondary.hex(),
        "rippleColor" to y.rippleColor.hex(),
    )
}

/**
 * @param cover the colour the window read from the cover playing (null: none). Used only with
 *   "colours from the cover" on.
 * @param systemDark what Windows is set to, for "follow the system".
 */
internal fun themeValue(
    settings: ThemeSettings,
    cover: Int?,
    systemDark: Boolean,
): ThemeValue {
    val seed = if (settings.dynamicTheme && cover != null) Color(cover) else DefaultThemeColor
    val dark =
        when (settings.darkMode) {
            DarkMode.ON -> true
            DarkMode.OFF -> false
            DarkMode.AUTO -> systemDark
        }
    return ThemeValue(
        dark = dark,
        colors = colorsOf(dark, settings.pureBlack, seed),
        // The full-screen player is always dark and never pure black.
        player = colorsOf(true, false, seed),
    )
}

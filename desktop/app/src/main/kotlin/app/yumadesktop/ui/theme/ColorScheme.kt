/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from designsystem/src/main/kotlin/moe/rukamori/archivetune/ui/theme/ColorRoles.kt
 * and Theme.kt @ 525b6cf. Uses the pure-JVM copy of Google's Material colour utilities.
 */
package app.yumadesktop.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.dynamiccolor.DynamicColor
import com.materialkolor.dynamiccolor.MaterialDynamicColors
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.DynamicScheme
import com.materialkolor.scheme.SchemeFidelity
import com.materialkolor.scheme.SchemeNeutral

val DefaultThemeColor = Color(0xFFED5564)

/** The app colours generated from [seed]. [pureBlack] only affects the dark scheme. */
fun yumaColorScheme(
    dark: Boolean,
    pureBlack: Boolean = false,
    seed: Color = DefaultThemeColor,
): ColorScheme {
    val key = SchemeKey(dark, pureBlack, seed)
    synchronized(madeSchemes) { madeSchemes[key] }?.let { return it }
    val made = makeColorScheme(dark, pureBlack, seed)
    return synchronized(madeSchemes) { madeSchemes.getOrPut(key) { made } }
}

private data class SchemeKey(
    val dark: Boolean,
    val pureBlack: Boolean,
    val seed: Color,
)

/**
 * The last few schemes. Working one out takes some milliseconds, so it is done beside the cover's
 * colour, off the UI thread, and the screen then only looks it up.
 */
private val madeSchemes =
    object : LinkedHashMap<SchemeKey, ColorScheme>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<SchemeKey, ColorScheme>): Boolean = size > 8
    }

private fun makeColorScheme(
    dark: Boolean,
    pureBlack: Boolean,
    seed: Color,
): ColorScheme {
    val source = Hct.fromInt(seed.toArgb())
    // Same colour rules as the Android library upstream uses.
    val accent = SchemeFidelity(source, dark, 0.0, ColorSpec.SpecVersion.SPEC_2021).toComposeColorScheme()
    val calm = SchemeNeutral(source, dark, 0.0, ColorSpec.SpecVersion.SPEC_2021).toComposeColorScheme()
    // Desktop look: the colour of the cover is for buttons and highlights; the backgrounds and
    // the writing on them stay near-neutral, so a strong cover does not wash over the window.
    val scheme =
        accent.copy(
            background = calm.background,
            onBackground = calm.onBackground,
            surface = calm.surface,
            onSurface = calm.onSurface,
            surfaceVariant = calm.surfaceVariant,
            onSurfaceVariant = calm.onSurfaceVariant,
            surfaceBright = calm.surfaceBright,
            surfaceDim = calm.surfaceDim,
            surfaceContainerLowest = calm.surfaceContainerLowest,
            surfaceContainerLow = calm.surfaceContainerLow,
            surfaceContainer = calm.surfaceContainer,
            surfaceContainerHigh = calm.surfaceContainerHigh,
            surfaceContainerHighest = calm.surfaceContainerHighest,
            inverseSurface = calm.inverseSurface,
            inverseOnSurface = calm.inverseOnSurface,
            outline = calm.outline,
            outlineVariant = calm.outlineVariant,
        )
    return if (dark && pureBlack) scheme.copy(surface = Color.Black, background = Color.Black) else scheme
}

private fun DynamicScheme.toComposeColorScheme(): ColorScheme {
    val c = MaterialDynamicColors()
    val scheme = this

    fun argb(role: DynamicColor) = Color(role.getArgb(scheme))

    return ColorScheme(
        primary = argb(c.primary()),
        onPrimary = argb(c.onPrimary()),
        primaryContainer = argb(c.primaryContainer()),
        onPrimaryContainer = argb(c.onPrimaryContainer()),
        inversePrimary = argb(c.inversePrimary()),
        secondary = argb(c.secondary()),
        onSecondary = argb(c.onSecondary()),
        secondaryContainer = argb(c.secondaryContainer()),
        onSecondaryContainer = argb(c.onSecondaryContainer()),
        tertiary = argb(c.tertiary()),
        onTertiary = argb(c.onTertiary()),
        tertiaryContainer = argb(c.tertiaryContainer()),
        onTertiaryContainer = argb(c.onTertiaryContainer()),
        background = argb(c.background()),
        onBackground = argb(c.onBackground()),
        surface = argb(c.surface()),
        onSurface = argb(c.onSurface()),
        surfaceVariant = argb(c.surfaceVariant()),
        onSurfaceVariant = argb(c.onSurfaceVariant()),
        surfaceTint = argb(c.surfaceTint()),
        inverseSurface = argb(c.inverseSurface()),
        inverseOnSurface = argb(c.inverseOnSurface()),
        error = argb(c.error()),
        onError = argb(c.onError()),
        errorContainer = argb(c.errorContainer()),
        onErrorContainer = argb(c.onErrorContainer()),
        outline = argb(c.outline()),
        outlineVariant = argb(c.outlineVariant()),
        scrim = argb(c.scrim()),
        surfaceBright = argb(c.surfaceBright()),
        surfaceDim = argb(c.surfaceDim()),
        surfaceContainer = argb(c.surfaceContainer()),
        surfaceContainerHigh = argb(c.surfaceContainerHigh()),
        surfaceContainerHighest = argb(c.surfaceContainerHighest()),
        surfaceContainerLow = argb(c.surfaceContainerLow()),
        surfaceContainerLowest = argb(c.surfaceContainerLowest()),
        primaryFixed = argb(c.primaryFixed()),
        primaryFixedDim = argb(c.primaryFixedDim()),
        onPrimaryFixed = argb(c.onPrimaryFixed()),
        onPrimaryFixedVariant = argb(c.onPrimaryFixedVariant()),
        secondaryFixed = argb(c.secondaryFixed()),
        secondaryFixedDim = argb(c.secondaryFixedDim()),
        onSecondaryFixed = argb(c.onSecondaryFixed()),
        onSecondaryFixedVariant = argb(c.onSecondaryFixedVariant()),
        tertiaryFixed = argb(c.tertiaryFixed()),
        tertiaryFixedDim = argb(c.tertiaryFixedDim()),
        onTertiaryFixed = argb(c.onTertiaryFixed()),
        onTertiaryFixedVariant = argb(c.onTertiaryFixedVariant()),
    )
}

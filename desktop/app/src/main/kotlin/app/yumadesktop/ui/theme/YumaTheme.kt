/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from designsystem/src/main/kotlin/moe/rukamori/archivetune/ui/theme/Theme.kt @ 525b6cf
 */
package app.yumadesktop.ui.theme

import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.ui.yds.LocalBlurRadius
import app.yumadesktop.ui.yds.LocalDisableAnimations
import app.yumadesktop.ui.yds.LocalDisableBlur

val YumaShapes =
    Shapes(
        extraSmall = RoundedCornerShape(8.dp),
        small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(16.dp),
        large = RoundedCornerShape(24.dp),
        extraLarge = RoundedCornerShape(32.dp),
    )

/** Whether these settings mean the dark look right now. */
@Composable
fun ThemeSettings.isDark(): Boolean =
    when (darkMode) {
        DarkMode.ON -> true
        DarkMode.OFF -> false
        DarkMode.AUTO -> isSystemInDarkTheme()
    }

/** Material3 theme plus the YDS tokens in [LocalYumaColors]. */
@Composable
fun YumaTheme(
    settings: ThemeSettings = ThemeSettings(),
    seed: Color = DefaultThemeColor,
    content: @Composable () -> Unit,
) {
    val dark = settings.isDark()
    val colors = remember(dark, settings.pureBlack, seed) { yumaColorScheme(dark, settings.pureBlack, seed) }
    val yumaColors = remember(colors, dark) { if (dark) darkYumaColorScheme(colors) else lightYumaColorScheme(colors) }

    MaterialTheme(colorScheme = colors, typography = yumaTypography(), shapes = YumaShapes) {
        // Desktop scroll bars default to black, which disappears on dark backgrounds.
        val scrollbar =
            LocalScrollbarStyle.current.copy(
                unhoverColor = colors.onSurface.copy(alpha = 0.18f),
                hoverColor = colors.onSurface.copy(alpha = 0.45f),
            )
        CompositionLocalProvider(
            LocalYumaColors provides yumaColors,
            LocalScrollbarStyle provides scrollbar,
            LocalDisableAnimations provides settings.disableAnimations,
            LocalDisableBlur provides settings.disableBlur,
            LocalBlurRadius provides settings.blurRadius,
            content = content,
        )
    }
}

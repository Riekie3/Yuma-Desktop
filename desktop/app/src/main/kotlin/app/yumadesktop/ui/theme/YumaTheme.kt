/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from designsystem/src/main/kotlin/moe/rukamori/archivetune/ui/theme/Theme.kt @ 525b6cf
 */
package app.yumadesktop.ui.theme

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

val YumaShapes =
    Shapes(
        extraSmall = RoundedCornerShape(8.dp),
        small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(16.dp),
        large = RoundedCornerShape(24.dp),
        extraLarge = RoundedCornerShape(32.dp),
    )

/** Material3 theme plus the YDS tokens in [LocalYumaColors]. */
@Composable
fun YumaTheme(
    settings: ThemeSettings = ThemeSettings(),
    seed: Color = DefaultThemeColor,
    content: @Composable () -> Unit,
) {
    val dark =
        when (settings.darkMode) {
            DarkMode.ON -> true
            DarkMode.OFF -> false
            DarkMode.AUTO -> isSystemInDarkTheme()
        }
    val colors = remember(dark, settings.pureBlack, seed) { yumaColorScheme(dark, settings.pureBlack, seed) }
    val yumaColors = remember(colors, dark) { if (dark) darkYumaColorScheme(colors) else lightYumaColorScheme(colors) }

    MaterialTheme(colorScheme = colors, typography = yumaTypography(), shapes = YumaShapes) {
        CompositionLocalProvider(LocalYumaColors provides yumaColors, content = content)
    }
}

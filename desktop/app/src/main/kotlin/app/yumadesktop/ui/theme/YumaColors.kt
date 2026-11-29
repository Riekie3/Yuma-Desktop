/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from designsystem/src/main/kotlin/moe/rukamori/archivetune/ui/theme/YumaTheme.kt @ 525b6cf
 */
package app.yumadesktop.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Extra YDS colour tokens on top of Material3. */
@Immutable
data class YumaColorScheme(
    val glassBackground: Color,
    val glassBorder: Color,
    val cardBackgroundOpaque: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val rippleColor: Color,
)

fun lightYumaColorScheme(colorScheme: ColorScheme): YumaColorScheme =
    YumaColorScheme(
        glassBackground = Color.White.copy(alpha = 0.65f),
        glassBorder = colorScheme.primary.copy(alpha = 0.14f),
        cardBackgroundOpaque = colorScheme.surfaceContainerLow,
        textPrimary = colorScheme.onSurface,
        textSecondary = colorScheme.onSurface.copy(alpha = 0.65f),
        rippleColor = colorScheme.onSurface.copy(alpha = 0.12f),
    )

fun darkYumaColorScheme(colorScheme: ColorScheme): YumaColorScheme =
    YumaColorScheme(
        glassBackground = colorScheme.onSurface.copy(alpha = 0.08f),
        glassBorder = colorScheme.primary.copy(alpha = 0.10f),
        cardBackgroundOpaque = Color(0xFF1C1C1E),
        textPrimary = colorScheme.onSurface,
        textSecondary = colorScheme.onSurface.copy(alpha = 0.65f),
        rippleColor = colorScheme.onSurface.copy(alpha = 0.16f),
    )

val LocalYumaColors =
    staticCompositionLocalOf<YumaColorScheme> {
        error("No YumaColorScheme provided. Wrap the content in YumaTheme.")
    }

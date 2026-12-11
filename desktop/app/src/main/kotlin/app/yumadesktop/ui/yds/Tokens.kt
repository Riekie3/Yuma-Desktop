/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from designsystem/src/main/kotlin/moe/rukamori/archivetune/constants/Dimensions.kt,
 * ui/settings/SettingsDimensions.kt and AnimationPreferences.kt @ 525b6cf.
 * Only the values the desktop app uses; phone navigation bars and sheets are left out.
 */
package app.yumadesktop.ui.yds

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

object YdsDimens {
    val ListItemHeight = 64.dp
    val ListThumbnailSize = 48.dp
    val GridThumbnailHeight = 160.dp
    val AlbumThumbnailSize = 200.dp
    val ThumbnailCornerRadius = 10.dp
    val GridThumbnailCornerRadius = 14.dp

    val GlassCornerRadius = 20.dp
    val GlassBorderThickness = 1.dp
    val CoverBorderThickness = 1.dp
    const val CoverBorderAlpha = 0.14f

    const val BlurRadiusMin = 4f
    const val BlurRadiusMax = 40f
    const val BlurRadiusDefault = 24f
    const val HazeTintAlpha = 0.65f
    const val HazePureBlackTintAlpha = 0.75f
    const val HazeNoiseFactor = 0.02f

    val SettingsGroupCornerRadius = 24.dp
}

/** Android's "Disable animations": nothing shimmers, scrolls, springs or fades. */
val LocalDisableAnimations = compositionLocalOf { false }

/** Android's "Disable blur effects": glass panels become plain tinted ones. */
val LocalDisableBlur = compositionLocalOf { false }

/** How strong the blur is, in dp. */
val LocalBlurRadius = compositionLocalOf { YdsDimens.BlurRadiusDefault }

object YdsAnimations {
    const val PressScale = 0.96f
    private const val PRESS_DAMPING = 0.6f
    private const val RESIZE_DAMPING = 0.8f

    @Composable
    fun <T> pressSpring(): FiniteAnimationSpec<T> =
        if (LocalDisableAnimations.current) snap() else spring(PRESS_DAMPING, Spring.StiffnessMedium)

    @Composable
    fun <T> resizeSpring(): FiniteAnimationSpec<T> =
        if (LocalDisableAnimations.current) snap() else spring(RESIZE_DAMPING, Spring.StiffnessMedium)
}

/** The soft fill behind a selected row or a small badge. */
internal fun Color.softened(alpha: Float = 0.12f): Color = copy(alpha = alpha)

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

/** The space between the window's panels, and between them and its edge. */
val PanelGap = 8.dp

val PanelShape = RoundedCornerShape(16.dp)

/** The colour behind the panels: darker than them in the dark look, greyer in the light one. */
val ColorScheme.windowBase: Color
    get() = if (surface.luminance() < 0.5f) lerp(surface, Color.Black, 0.55f) else surfaceContainer

/** The thin edge that sets a panel off, also on pure black. */
val panelBorder: BorderStroke
    @Composable get() = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

/** Rounds a part of the window into a panel. What is inside still paints its own background. */
@Composable
fun Modifier.panel(): Modifier = clip(PanelShape).border(panelBorder, PanelShape)

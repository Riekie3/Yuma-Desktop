/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_nothing_playing
import app.yumadesktop.resources.desktop_previous
import app.yumadesktop.resources.music_note
import app.yumadesktop.resources.next
import app.yumadesktop.resources.play
import app.yumadesktop.resources.skip_next
import app.yumadesktop.resources.skip_previous
import app.yumadesktop.ui.theme.LocalYumaColors
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Empty placeholder; the player (Phase 2) fills it in. */
@Composable
fun NowPlayingBar(modifier: Modifier = Modifier) {
    val secondary = LocalYumaColors.current.textSecondary
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth().testTag("now-playing-bar"),
    ) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.height(80.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(52.dp)
                            .clip(MaterialTheme.shapes.extraSmall)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(Res.drawable.music_note), null, tint = secondary)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        stringResource(Res.string.desktop_nothing_playing),
                        style = MaterialTheme.typography.bodyMedium,
                        color = secondary,
                        maxLines = 1,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DisabledControl(Res.drawable.skip_previous, Res.string.desktop_previous)
                    DisabledControl(Res.drawable.play, Res.string.play)
                    DisabledControl(Res.drawable.skip_next, Res.string.next)
                }
                // Keeps the controls centred; seek and volume go here later.
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun DisabledControl(
    icon: DrawableResource,
    label: StringResource,
) {
    IconButton(onClick = {}, enabled = false) {
        Icon(painterResource(icon), contentDescription = stringResource(label), modifier = Modifier.size(24.dp))
    }
}

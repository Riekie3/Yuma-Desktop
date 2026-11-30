/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_blocked_artists
import app.yumadesktop.resources.desktop_content
import app.yumadesktop.resources.desktop_hide_explicit_description
import app.yumadesktop.resources.desktop_hide_video_description
import app.yumadesktop.resources.desktop_no_blocked_artists
import app.yumadesktop.resources.hide_explicit
import app.yumadesktop.resources.hide_video
import app.yumadesktop.resources.unblock_artist
import app.yumadesktop.settings.HideExplicitKey
import app.yumadesktop.settings.HideVideoKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.library.LocalLibrary
import org.jetbrains.compose.resources.stringResource

/** What to leave out: explicit songs, music videos and blocked artists. */
@Composable
internal fun ContentSettings(settings: SettingsStore) {
    SettingsSection(stringResource(Res.string.desktop_content))
    SwitchSetting(
        settings = settings,
        key = HideExplicitKey,
        default = false,
        title = stringResource(Res.string.hide_explicit),
        description = stringResource(Res.string.desktop_hide_explicit_description),
        testTag = "setting-hide-explicit",
    )
    SwitchSetting(
        settings = settings,
        key = HideVideoKey,
        default = false,
        title = stringResource(Res.string.hide_video),
        description = stringResource(Res.string.desktop_hide_video_description),
        testTag = "setting-hide-video",
    )
    BlockedArtists()
}

@Composable
private fun BlockedArtists() {
    val library = LocalLibrary.current ?: return
    val artists by remember(library) { library.artistBlocks.blocked }.collectAsState(null)
    val blocked = artists ?: return

    Text(
        stringResource(Res.string.desktop_blocked_artists),
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
    if (blocked.isEmpty()) Hint(stringResource(Res.string.desktop_no_blocked_artists))
    for (artist in blocked) {
        Row(Modifier.fillMaxWidth().testTag("blocked-artist"), verticalAlignment = Alignment.CenterVertically) {
            Text(artist.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            TextButton(
                onClick = { library.artistBlocks.unblock(artist) },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("unblock-artist"),
            ) {
                Text(stringResource(Res.string.unblock_artist))
            }
        }
    }
}

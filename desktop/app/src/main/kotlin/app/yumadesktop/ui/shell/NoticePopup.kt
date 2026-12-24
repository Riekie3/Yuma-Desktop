/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_added_to_downloads
import app.yumadesktop.resources.disliked_track
import app.yumadesktop.resources.undo
import app.yumadesktop.ui.library.message
import app.yumadesktop.resources.added_to_playlist
import app.yumadesktop.resources.desktop_already_in_playlist
import app.yumadesktop.resources.desktop_artist_blocked
import app.yumadesktop.resources.desktop_like_not_sent
import app.yumadesktop.resources.desktop_save_not_sent
import app.yumadesktop.resources.link_copied
import app.yumadesktop.resources.desktop_added_to_queue
import app.yumadesktop.resources.desktop_playing_next
import app.yumadesktop.resources.desktop_playlist_not_changed
import app.yumadesktop.resources.desktop_songs_not_read
import app.yumadesktop.resources.desktop_save_failed
import app.yumadesktop.resources.desktop_skipped_non_music
import app.yumadesktop.resources.desktop_skipped_part
import app.yumadesktop.resources.desktop_song_skipped
import app.yumadesktop.resources.desktop_speed_dial_full
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.stringResource

private const val ShownForMs = 3_000L

/** A message with something to press stays longer. */
private const val ShownWithActionForMs = 6_000L

/** Shows the newest [Notice] for a few seconds. */
@Composable
fun NoticePopup(
    notices: Notices,
    modifier: Modifier = Modifier,
) {
    var shown by remember { mutableStateOf<Notice?>(null) }
    LaunchedEffect(notices) {
        notices.messages.collectLatest {
            shown = it
            delay(if (it is Notice.Disliked) ShownWithActionForMs else ShownForMs)
            shown = null
        }
    }
    val notice = shown ?: return
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.inverseSurface,
        shadowElevation = 6.dp,
        modifier = modifier.padding(12.dp).testTag("notice"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                notice.text(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.inverseOnSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
            if (notice is Notice.Disliked) {
                TextButton(
                    onClick = {
                        shown = null
                        notice.undo()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.inversePrimary),
                    modifier = Modifier.padding(end = 6.dp).pointerHoverIcon(PointerIcon.Hand).testTag("notice-undo"),
                ) {
                    Text(stringResource(Res.string.undo))
                }
            }
        }
    }
}

@Composable
private fun Notice.text(): String =
    when (this) {
        is Notice.SkippedPart ->
            stringResource(if (nonMusicOnly) Res.string.desktop_skipped_non_music else Res.string.desktop_skipped_part)
        is Notice.SongSkipped -> stringResource(Res.string.desktop_song_skipped, title)
        is Notice.AddedToPlaylist -> stringResource(Res.string.added_to_playlist, playlist)
        is Notice.AlreadyInPlaylist -> stringResource(Res.string.desktop_already_in_playlist, playlist)
        is Notice.ArtistBlocked -> stringResource(Res.string.desktop_artist_blocked, name)
        is Notice.Disliked -> stringResource(Res.string.disliked_track)
        Notice.SpeedDialFull -> stringResource(Res.string.desktop_speed_dial_full)
        Notice.SaveFailed -> stringResource(Res.string.desktop_save_failed)
        Notice.LikeNotSent -> stringResource(Res.string.desktop_like_not_sent)
        Notice.SaveNotSent -> stringResource(Res.string.desktop_save_not_sent)
        Notice.LinkCopied -> stringResource(Res.string.link_copied)
        Notice.AddedToQueue -> stringResource(Res.string.desktop_added_to_queue)
        Notice.PlayingNext -> stringResource(Res.string.desktop_playing_next)
        Notice.SongsNotRead -> stringResource(Res.string.desktop_songs_not_read)
        Notice.AddedToDownloads -> stringResource(Res.string.desktop_added_to_downloads)
        is Notice.DownloadsStopped -> stringResource(reason.message)
        is Notice.PlaylistNotChanged -> stringResource(Res.string.desktop_playlist_not_changed, playlist)
    }

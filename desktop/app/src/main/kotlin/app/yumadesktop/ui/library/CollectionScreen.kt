/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.data.db.entities.Song
import app.yumadesktop.library.toTrack
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_no_library_songs
import app.yumadesktop.resources.desktop_song_count
import app.yumadesktop.resources.music_note
import app.yumadesktop.resources.play
import app.yumadesktop.resources.shuffle
import app.yumadesktop.ui.theme.LocalYumaColors
import kotlinx.coroutines.flow.Flow
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The library's songs of one album or artist, with Play and Shuffle. */
@Composable
fun CollectionScreen(
    songs: Flow<List<Song>>,
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
) {
    val saved by remember(songs) { songs }.collectAsState(null)
    val tracks = remember(saved) { saved?.map { it.toTrack() } } ?: return
    if (tracks.isEmpty()) {
        EmptyList(Res.drawable.music_note, stringResource(Res.string.desktop_no_library_songs))
        return
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        PlayButtons(tracks, onPlay)
        SongList(tracks, nowPlayingId, onPlay)
    }
}

/** Play, shuffle and the number of songs, above a list. [end] holds what else the page offers. */
@Composable
fun PlayButtons(
    tracks: List<Track>,
    onPlay: ((List<Track>, Int) -> Unit)?,
    end: @Composable () -> Unit = {},
) {
    val canPlay = onPlay != null && tracks.isNotEmpty()
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            onClick = { onPlay?.invoke(tracks, PlayerController.FROM_START) },
            enabled = canPlay,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("playlist-play"),
        ) {
            Icon(painterResource(Res.drawable.play), null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(Res.string.play))
        }
        OutlinedButton(
            onClick = { onPlay?.invoke(tracks.shuffled(), PlayerController.FROM_START) },
            enabled = canPlay,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("playlist-shuffle"),
        ) {
            Icon(painterResource(Res.drawable.shuffle), null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(Res.string.shuffle))
        }
        DownloadAllButtons(tracks)
        Text(
            stringResource(Res.string.desktop_song_count, tracks.size),
            style = MaterialTheme.typography.bodySmall,
            color = LocalYumaColors.current.textSecondary,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        end()
    }
}

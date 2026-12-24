/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.disliked_hint
import app.yumadesktop.resources.no_disliked_songs
import app.yumadesktop.resources.remove_dislike
import app.yumadesktop.resources.thumb_down
import app.yumadesktop.resources.thumb_down_border
import app.yumadesktop.resources.unknown_song
import app.yumadesktop.ui.theme.LocalYumaColors
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The songs passed over because of a thumb down, each with a button that takes it back. A click
 * plays that song alone: the rest of this list would be skipped anyway.
 */
@Composable
internal fun DislikedList(
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
) {
    val library = LocalLibrary.current ?: return
    val saved by remember(library) { library.dislikes.tracks }.collectAsState(null)
    val tracks = saved ?: return
    if (tracks.isEmpty()) {
        EmptyList(Res.drawable.thumb_down_border, stringResource(Res.string.no_disliked_songs))
        return
    }
    val unknown = stringResource(Res.string.unknown_song)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(
            stringResource(Res.string.disliked_hint),
            style = MaterialTheme.typography.bodySmall,
            color = LocalYumaColors.current.textSecondary,
            modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
        )
        ListWithScrollbar("disliked-list") {
            items(tracks, key = { it.id }) { saved ->
                // A song disliked before its details were kept has only its id.
                val track = if (saved.title.isBlank()) saved.copy(title = unknown, artists = saved.id) else saved
                TrackRow(
                    track = track,
                    playing = track.id == nowPlayingId,
                    onClick = onPlay?.let { start -> { start(listOf(track), 0) } },
                    testTag = "disliked-song",
                    trailing = {
                        IconButton(
                            onClick = { library.dislikes.toggle(track) },
                            modifier = Modifier.size(36.dp).pointerHoverIcon(PointerIcon.Hand).testTag("remove-dislike"),
                        ) {
                            Icon(
                                painterResource(Res.drawable.thumb_down),
                                contentDescription = stringResource(Res.string.remove_dislike),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                )
            }
        }
    }
}

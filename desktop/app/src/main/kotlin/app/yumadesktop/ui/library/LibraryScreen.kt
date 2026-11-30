/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.add
import app.yumadesktop.resources.create_playlist
import app.yumadesktop.resources.desktop_no_playlists
import app.yumadesktop.resources.queue_music
import app.yumadesktop.ui.shell.Screen
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The saved music. So far its playlists (task 3.5 adds songs, albums and artists). */
@Composable
fun LibraryScreen(onOpen: (Screen) -> Unit) {
    val library = LocalLibrary.current ?: return
    val playlists by remember(library) { library.playlists.all() }.collectAsState(null)
    var creating by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Button(
            onClick = { creating = true },
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("playlist-create"),
        ) {
            Icon(painterResource(Res.drawable.add), null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(Res.string.create_playlist))
        }
        val saved = playlists ?: return@Column
        if (saved.isEmpty()) {
            EmptyList(Res.drawable.queue_music, stringResource(Res.string.desktop_no_playlists))
        } else {
            ListWithScrollbar("library-list", modifier = Modifier.padding(top = 8.dp)) {
                items(saved, key = { it.id }) { playlist ->
                    PlaylistRow(playlist) { onOpen(Screen.Playlist(playlist.id, playlist.playlist.name)) }
                }
            }
        }
    }

    if (creating) CreatePlaylistDialog(onDismiss = { creating = false })
}

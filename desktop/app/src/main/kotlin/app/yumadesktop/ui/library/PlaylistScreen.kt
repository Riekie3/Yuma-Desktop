/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.data.db.entities.Playlist
import app.yumadesktop.data.db.entities.PlaylistSong
import app.yumadesktop.library.SpeedDialPin
import app.yumadesktop.library.SpeedDialPinType
import app.yumadesktop.library.toTrack
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.delete
import app.yumadesktop.resources.delete_playlist_confirm
import app.yumadesktop.resources.desktop_drag_to_reorder
import app.yumadesktop.resources.desktop_playlist_empty
import app.yumadesktop.resources.desktop_rename
import app.yumadesktop.resources.drag_handle
import app.yumadesktop.resources.edit
import app.yumadesktop.resources.label
import app.yumadesktop.resources.manage_tags
import app.yumadesktop.resources.playlist_name
import app.yumadesktop.resources.push_pin
import app.yumadesktop.resources.queue_music
import app.yumadesktop.resources.remove_from_playlist
import app.yumadesktop.resources.save
import app.yumadesktop.ui.theme.LocalYumaColors
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** One playlist: play it, reorder it by dragging, rename or delete it. [onDeleted] leaves the page. */
@Composable
fun PlaylistScreen(
    playlistId: String,
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
    onDeleted: () -> Unit,
) {
    val library = LocalLibrary.current ?: return
    val playlist by remember(library, playlistId) { library.playlists.playlist(playlistId) }.collectAsState(null)
    val saved by remember(library, playlistId) { library.playlists.songs(playlistId) }.collectAsState(null)
    val songs = saved ?: return // still reading
    // While a song is dragged the list shows the new order at once; the database follows on release.
    var shown by remember { mutableStateOf(songs) }
    LaunchedEffect(songs) { shown = songs }
    val tracks = remember(shown) { shown.map { it.song.toTrack() } }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        playlist?.let { PlaylistHeader(it, tracks, onPlay, onDeleted) }
        if (shown.isEmpty()) {
            EmptyList(Res.drawable.queue_music, stringResource(Res.string.desktop_playlist_empty))
            return@Column
        }

        val listState = rememberLazyListState()
        val reorder =
            rememberReorderableLazyListState(listState) { from, to ->
                shown = shown.toMutableList().apply { add(to.index, removeAt(from.index)) }
            }
        val removeLabel = stringResource(Res.string.remove_from_playlist)
        val dragLabel = stringResource(Res.string.desktop_drag_to_reorder)
        // Where the dragged song started.
        var dragged by remember { mutableStateOf<PlaylistSong?>(null) }
        val latest by rememberUpdatedState(songs)

        ListWithScrollbar("playlist-list", listState) {
            itemsIndexed(shown, key = { _, entry -> entry.map.id }) { index, entry ->
                ReorderableItem(reorder, key = entry.map.id) {
                    val track = remember(entry.song) { entry.song.toTrack() }
                    TrackRow(
                        track = track,
                        playing = track.id == nowPlayingId,
                        onClick = onPlay?.let { start -> { start(tracks, index) } },
                        testTag = "playlist-song",
                        menu = listOf(MenuAction(removeLabel) { library.playlists.remove(entry.map) }),
                        // Solid only while it is being dragged over the others.
                        background =
                            if (dragged?.map?.id == entry.map.id) {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            } else {
                                Color.Transparent
                            },
                        // The whole row can be dragged; a click without moving plays the song.
                        modifier =
                            Modifier.draggableHandle(
                                onDragStarted = { dragged = entry },
                                onDragStopped = {
                                    val start = dragged ?: return@draggableHandle
                                    dragged = null
                                    // The song now sits where another one was: move it to that position.
                                    val end = shown.indexOfFirst { it.map.id == start.map.id }
                                    val target = latest.getOrNull(end) ?: return@draggableHandle
                                    library.playlists.move(playlistId, start.map.position, target.map.position)
                                },
                            ),
                        leading = {
                            Icon(
                                painterResource(Res.drawable.drag_handle),
                                contentDescription = dragLabel,
                                tint = LocalYumaColors.current.textSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaylistHeader(
    playlist: Playlist,
    tracks: List<Track>,
    onPlay: ((List<Track>, Int) -> Unit)?,
    onDeleted: () -> Unit,
) {
    val library = LocalLibrary.current ?: return
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var tagging by remember { mutableStateOf(false) }
    val pin = remember(playlist.id) { SpeedDialPin(SpeedDialPinType.PLAYLIST, playlist.id) }
    val tags by remember(library, playlist.id) { library.tags.tagsOf(playlist.id) }.collectAsState(emptyList())

    PlayButtons(tracks, onPlay) {
        HeaderIcon(Res.drawable.label, stringResource(Res.string.manage_tags), "playlist-tags") { tagging = true }
        HeaderIcon(
            Res.drawable.push_pin,
            pinLabel(pin),
            "playlist-pin",
            tint = if (isPinned(pin)) MaterialTheme.colorScheme.primary else LocalContentColor.current,
        ) { library.speedDial.toggle(pin) }
        if (playlist.playlist.isEditable) {
            HeaderIcon(Res.drawable.edit, stringResource(Res.string.desktop_rename), "playlist-rename") { renaming = true }
        }
        HeaderIcon(Res.drawable.delete, stringResource(Res.string.delete), "playlist-delete") { deleting = true }
    }
    if (tags.isNotEmpty()) {
        FlowRow(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (tag in tags) TagChip(tag, selected = true, testTag = "playlist-tag") { tagging = true }
        }
    }
    if (tagging) ManageTagsDialog(playlist.id, onDismiss = { tagging = false })

    if (renaming) {
        NameDialog(
            title = stringResource(Res.string.desktop_rename),
            label = stringResource(Res.string.playlist_name),
            confirm = stringResource(Res.string.save),
            initial = playlist.playlist.name,
            onConfirm = { library.playlists.rename(playlist.id, it) },
            onDismiss = { renaming = false },
        )
    }
    if (deleting) {
        ConfirmDialog(
            text = stringResource(Res.string.delete_playlist_confirm, playlist.playlist.name),
            confirm = stringResource(Res.string.delete),
            onConfirm = {
                library.speedDial.remove(pin)
                library.playlists.delete(playlist.id)
                onDeleted()
            },
            onDismiss = { deleting = false },
        )
    }
}

@Composable
fun HeaderIcon(
    icon: DrawableResource,
    label: String,
    testTag: String,
    tint: Color = LocalContentColor.current,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag(testTag)) {
        Icon(painterResource(icon), contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
    }
}

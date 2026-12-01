/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.add
import app.yumadesktop.resources.add_to_playlist
import app.yumadesktop.resources.cancel
import app.yumadesktop.resources.create_playlist
import app.yumadesktop.resources.desktop_song_count
import app.yumadesktop.resources.playlist_name
import app.yumadesktop.resources.queue_music
import app.yumadesktop.resources.save
import app.yumadesktop.ui.shell.reportsTextFocus
import app.yumadesktop.ui.theme.LocalYumaColors
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Dialogs a right-click menu opens: the menu is gone by then, so the window holds them. */
@Stable
class LibraryDialogState {
    /** The songs being added to a playlist, while that dialog is open. */
    var addToPlaylist by mutableStateOf<List<Track>?>(null)
}

val LocalLibraryDialogs = staticCompositionLocalOf<LibraryDialogState?> { null }

/** Draws whatever [state] asks for. */
@Composable
fun LibraryDialogs(state: LibraryDialogState) {
    state.addToPlaylist?.let { tracks ->
        AddToPlaylistDialog(tracks, onDismiss = { state.addToPlaylist = null })
    }
}

/** One text box and two buttons, for naming something. Enter confirms. */
@Composable
fun NameDialog(
    title: String,
    label: String,
    confirm: String,
    initial: String = "",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    fun done() {
        if (text.text.isBlank()) return
        onDismiss()
        onConfirm(text.text)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(label) },
                singleLine = true,
                modifier =
                    Modifier
                        .focusRequester(focus)
                        .reportsTextFocus()
                        .testTag("name-field")
                        .onPreviewKeyEvent { event ->
                            val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
                            if (enter && event.type == KeyEventType.KeyDown) done()
                            enter
                        },
            )
        },
        confirmButton = {
            TextButton(onClick = ::done, enabled = text.text.isNotBlank(), modifier = Modifier.testTag("dialog-confirm")) {
                Text(confirm)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("dialog-cancel")) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}

/** Asks for the name of a new playlist and makes it, holding [tracks]. */
@Composable
fun CreatePlaylistDialog(
    tracks: List<Track> = emptyList(),
    onDismiss: () -> Unit,
) {
    val library = LocalLibrary.current ?: return
    NameDialog(
        title = stringResource(Res.string.create_playlist),
        label = stringResource(Res.string.playlist_name),
        confirm = stringResource(Res.string.save),
        onConfirm = { library.playlists.create(it, tracks) },
        onDismiss = onDismiss,
    )
}

/** Picks the playlist a song goes into, or makes a new one for it. */
@Composable
private fun AddToPlaylistDialog(
    tracks: List<Track>,
    onDismiss: () -> Unit,
) {
    val library = LocalLibrary.current ?: return
    val playlists by remember(library) { library.playlists.editable }.collectAsState(emptyList())
    var creating by remember { mutableStateOf(false) }
    if (creating) {
        CreatePlaylistDialog(tracks, onDismiss)
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.add_to_playlist)) },
        text = {
            Column(Modifier.width(360.dp)) {
                ChoiceLine(
                    icon = { Icon(painterResource(Res.drawable.add), null, Modifier.size(20.dp)) },
                    title = stringResource(Res.string.create_playlist),
                    detail = null,
                    testTag = "add-new-playlist",
                    onClick = { creating = true },
                )
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    // Newest first.
                    items(playlists.asReversed(), key = { it.id }) { playlist ->
                        ChoiceLine(
                            icon = { Icon(painterResource(Res.drawable.queue_music), null, Modifier.size(20.dp)) },
                            title = playlist.playlist.name,
                            detail = stringResource(Res.string.desktop_song_count, playlist.songCount),
                            testTag = "add-to-playlist-row",
                            onClick = {
                                library.playlists.add(playlist.id, tracks)
                                onDismiss()
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("dialog-cancel")) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}

@Composable
private fun ChoiceLine(
    icon: @Composable () -> Unit,
    title: String,
    detail: String?,
    testTag: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(MaterialTheme.shapes.small)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .testTag(testTag)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Spacer(Modifier.width(12.dp))
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (detail != null) {
            Text(detail, style = MaterialTheme.typography.bodySmall, color = LocalYumaColors.current.textSecondary)
        }
    }
}

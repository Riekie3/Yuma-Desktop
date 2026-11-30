/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.DefaultContextMenuRepresentation
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.library.Library
import app.yumadesktop.library.SpeedDialPin
import app.yumadesktop.library.SpeedDialPinType
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.action_like
import app.yumadesktop.resources.action_remove_like
import app.yumadesktop.resources.add_to_playlist
import app.yumadesktop.resources.desktop_block_named
import app.yumadesktop.resources.favorite
import app.yumadesktop.resources.favorite_border
import app.yumadesktop.ui.theme.LocalYumaColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** A song with a long list of artists does not fill the menu with them. */
private const val MAX_BLOCK_ACTIONS = 3

/** The saved music, for the hearts and menus. Null where there is none (some tests). */
val LocalLibrary = staticCompositionLocalOf<Library?> { null }

/** One line of a right-click menu. */
class MenuAction(
    val label: String,
    val onClick: () -> Unit,
)

/** Right-clicking [content] offers [actions], in the app's colours. */
@Composable
fun YumaMenu(
    actions: () -> List<MenuAction>,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val style =
        remember(colors) {
            DefaultContextMenuRepresentation(
                backgroundColor = colors.surfaceContainerHighest,
                textColor = colors.onSurface,
                itemHoverColor = colors.onSurface.copy(alpha = 0.1f),
            )
        }
    CompositionLocalProvider(LocalContextMenuRepresentation provides style) {
        ContextMenuArea(items = { actions().map { ContextMenuItem(it.label, it.onClick) } }, content = content)
    }
}

/**
 * The right-click menu of a song, wherever it is listed. [extra] adds what only makes sense in
 * that list (remove from history, from this playlist, …).
 */
@Composable
fun SongMenu(
    track: Track,
    extra: List<MenuAction> = emptyList(),
    content: @Composable () -> Unit,
) {
    val library = LocalLibrary.current
    if (library == null) {
        if (extra.isEmpty()) content() else YumaMenu({ extra }, content)
        return
    }
    val dialogs = LocalLibraryDialogs.current
    val liked = isLiked(track.id)
    val likeLabel = stringResource(if (liked) Res.string.action_remove_like else Res.string.action_like)
    val addLabel = stringResource(Res.string.add_to_playlist)
    val pinning = pinLabel(SpeedDialPin(SpeedDialPinType.SONG, track.id))
    // Only an artist with an id can be blocked, as on Android.
    val blockable =
        track.artistList
            .filter { !it.id.isNullOrBlank() && it.name.isNotBlank() }
            .take(MAX_BLOCK_ACTIONS)
            .map { it to stringResource(Res.string.desktop_block_named, it.name) }
    YumaMenu(
        actions = {
            buildList {
                add(MenuAction(likeLabel) { library.likes.toggle(track) })
                if (dialogs != null) add(MenuAction(addLabel) { dialogs.addToPlaylist = track })
                add(MenuAction(pinning) { library.speedDial.toggle(track) })
                addAll(extra)
                for ((artist, label) in blockable) {
                    add(MenuAction(label) { library.artistBlocks.block(artist.id!!, artist.name) })
                }
            }
        },
        content = content,
    )
}

@Composable
fun isLiked(songId: String): Boolean {
    val library = LocalLibrary.current ?: return false
    val liked by
        remember(library, songId) { library.likes.likedIds.map { songId in it }.distinctUntilChanged() }
            .collectAsState(songId in library.likes.likedIds.value)
    return liked
}

/**
 * The heart of a song. A song that is not liked only shows it when [offer] is true (the row is
 * pointed at); the space is kept either way, so rows do not jump.
 */
@Composable
fun LikeButton(
    track: Track,
    offer: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val library = LocalLibrary.current ?: return
    val liked = isLiked(track.id)
    if (!liked && !offer) {
        Spacer(modifier.size(36.dp))
        return
    }
    IconButton(
        onClick = { library.likes.toggle(track) },
        modifier = modifier.size(36.dp).pointerHoverIcon(PointerIcon.Hand).testTag("like"),
    ) {
        Icon(
            painterResource(if (liked) Res.drawable.favorite else Res.drawable.favorite_border),
            contentDescription = stringResource(if (liked) Res.string.action_remove_like else Res.string.action_like),
            tint = if (liked) MaterialTheme.colorScheme.primary else LocalYumaColors.current.textSecondary,
            modifier = Modifier.size(18.dp),
        )
    }
}

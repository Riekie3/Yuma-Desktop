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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.yumadesktop.library.Library
import app.yumadesktop.library.SpeedDialPin
import app.yumadesktop.library.SpeedDialPinType
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.action_like
import app.yumadesktop.resources.action_remove_like
import app.yumadesktop.resources.dislike
import app.yumadesktop.resources.favorite
import app.yumadesktop.resources.favorite_border
import app.yumadesktop.resources.remove_dislike
import app.yumadesktop.resources.thumb_down
import app.yumadesktop.resources.thumb_down_border
import app.yumadesktop.ui.items.albumScreen
import app.yumadesktop.ui.items.blockChoices
import app.yumadesktop.ui.items.linkChoice
import app.yumadesktop.ui.items.pageChoices
import app.yumadesktop.ui.items.playlistChoice
import app.yumadesktop.ui.items.queueChoices
import app.yumadesktop.ui.theme.LocalYumaColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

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
 * that list (remove from history, from this playlist, …). The queue itself offers its own
 * queue choices, so it turns [queueActions] off.
 */
@Composable
fun SongMenu(
    track: Track,
    extra: List<MenuAction> = emptyList(),
    queueActions: Boolean = true,
    content: @Composable () -> Unit,
) {
    val library = LocalLibrary.current
    val queued = if (queueActions) queueChoices({ listOf(track) }) else emptyList()
    val adding = playlistChoice { listOf(track) }
    val liking =
        if (library == null) {
            emptyList()
        } else {
            val label = stringResource(if (isLiked(track.id)) Res.string.action_remove_like else Res.string.action_like)
            listOf(MenuAction(label) { library.likes.toggle(track) })
        }
    val disliking =
        if (library == null) {
            emptyList()
        } else {
            val label = stringResource(if (isDisliked(track.id)) Res.string.remove_dislike else Res.string.dislike)
            listOf(MenuAction(label) { library.dislikes.toggle(track) })
        }
    val pages = pageChoices(track.artistList, track.albumScreen())
    val link = linkChoice("https://music.youtube.com/watch?v=${track.id}")
    val pinning =
        if (library == null) {
            emptyList()
        } else {
            val label = pinLabel(SpeedDialPin(SpeedDialPinType.SONG, track.id))
            listOf(MenuAction(label) { library.speedDial.toggle(track) })
        }
    val keeping = downloadChoices(track)
    val actions = queued + adding + liking + disliking + keeping + pages + link + pinning + extra + blockChoices(track.artistList)
    if (actions.isEmpty()) content() else YumaMenu({ actions }, content)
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

@Composable
fun isDisliked(songId: String): Boolean {
    val library = LocalLibrary.current ?: return false
    val disliked by
        remember(library, songId) { library.dislikes.ids.map { songId in it }.distinctUntilChanged() }
            .collectAsState(songId in library.dislikes.ids.value)
    return disliked
}

/** The thumb down of the playing song. */
@Composable
fun DislikeButton(
    track: Track,
    modifier: Modifier = Modifier,
) {
    val library = LocalLibrary.current ?: return
    val disliked = isDisliked(track.id)
    IconButton(
        onClick = { library.dislikes.toggle(track) },
        modifier = modifier.size(36.dp).pointerHoverIcon(PointerIcon.Hand).semantics { selected = disliked }.testTag("dislike"),
    ) {
        Icon(
            painterResource(if (disliked) Res.drawable.thumb_down else Res.drawable.thumb_down_border),
            contentDescription = stringResource(if (disliked) Res.string.remove_dislike else Res.string.dislike),
            tint = if (disliked) MaterialTheme.colorScheme.primary else LocalYumaColors.current.textSecondary,
            modifier = Modifier.size(18.dp),
        )
    }
}

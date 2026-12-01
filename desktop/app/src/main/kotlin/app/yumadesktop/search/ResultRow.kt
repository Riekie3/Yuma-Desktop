/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.player.Track
import app.yumadesktop.player.toTrack
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.album
import app.yumadesktop.resources.artist
import app.yumadesktop.resources.block_artist
import app.yumadesktop.resources.desktop_explicit
import app.yumadesktop.resources.sort_by_album
import app.yumadesktop.resources.ep
import app.yumadesktop.resources.desktop_release_single
import app.yumadesktop.resources.explicit
import app.yumadesktop.resources.music_note
import app.yumadesktop.resources.queue_music
import app.yumadesktop.ui.images.resizeThumbnail
import app.yumadesktop.ui.library.LikeButton
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.library.MenuAction
import app.yumadesktop.ui.library.SongMenu
import app.yumadesktop.ui.library.YumaMenu
import app.yumadesktop.ui.theme.LocalYumaColors
import coil3.compose.AsyncImage
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.AlbumReleaseType
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val ThumbnailRequestPx = 96

/** `75` → `1:15`, `3725` → `1:02:05`. */
fun formatDuration(seconds: Int): String {
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    val rest = seconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, rest) else "%d:%02d".format(minutes, rest)
}

/**
 * One search result. [onClick] is null for results that cannot be opened yet (album, artist and
 * playlist pages come later). [playing] marks the song in the player. Songs have a heart and a
 * right-click menu.
 */
@Composable
fun ResultRow(
    item: YTItem,
    onClick: (() -> Unit)? = null,
    playing: Boolean = false,
) {
    val library = LocalLibrary.current
    if (item is SongItem) {
        val track = remember(item) { item.toTrack() }
        SongMenu(track) { ResultContent(item, onClick, playing, track) }
    } else if (item is ArtistItem && library != null) {
        val block = stringResource(Res.string.block_artist)
        YumaMenu(
            actions = { listOf(MenuAction(block) { library.artistBlocks.block(item.id, item.title, item.thumbnail) }) },
        ) { ResultContent(item, onClick, playing, null) }
    } else {
        ResultContent(item, onClick, playing, null)
    }
}

@Composable
private fun ResultContent(
    item: YTItem,
    onClick: (() -> Unit)?,
    playing: Boolean,
    track: Track?,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val secondary = LocalYumaColors.current.textSecondary

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(MaterialTheme.shapes.small)
                .background(if (hovered) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f) else Color.Transparent)
                .hoverable(interaction)
                .then(
                    if (onClick == null) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onClick),
                ).testTag("result-row")
                .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(item)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (playing) MaterialTheme.colorScheme.primary else Color.Unspecified,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.explicit) {
                    Icon(
                        painterResource(Res.drawable.explicit),
                        contentDescription = stringResource(Res.string.desktop_explicit),
                        tint = secondary,
                        modifier = Modifier.padding(end = 4.dp).size(16.dp),
                    )
                }
                Text(
                    resultSubtitle(item),
                    style = MaterialTheme.typography.bodySmall,
                    color = secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (track != null) {
            Spacer(Modifier.width(8.dp))
            LikeButton(track, offer = hovered)
        }
        val duration = (item as? SongItem)?.duration
        if (duration != null) {
            Spacer(Modifier.width(16.dp))
            Text(formatDuration(duration), style = MaterialTheme.typography.bodySmall, color = secondary)
        }
    }
}

/** The cover, with an icon underneath that shows while loading or when there is no picture. */
@Composable
private fun Cover(item: YTItem) {
    val shape = if (item is ArtistItem) CircleShape else MaterialTheme.shapes.extraSmall
    val icon =
        when (item) {
            is SongItem -> Res.drawable.music_note
            is AlbumItem -> Res.drawable.album
            is ArtistItem -> Res.drawable.artist
            is PlaylistItem -> Res.drawable.queue_music
        }
    Box(
        Modifier.size(48.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, tint = LocalYumaColors.current.textSecondary, modifier = Modifier.size(22.dp))
        val url = item.thumbnail
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = remember(url) { resizeThumbnail(url, ThumbnailRequestPx) },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** The line under an item's title: artists and album, or the kind of release and its year. */
@Composable
internal fun resultSubtitle(item: YTItem): String {
    val parts =
        when (item) {
            is SongItem -> listOf(item.artists.joinToString { it.name }, item.album?.name)
            is AlbumItem ->
                listOf(
                    stringResource(
                        when (item.releaseType) {
                            AlbumReleaseType.ALBUM -> Res.string.sort_by_album
                            AlbumReleaseType.SINGLE -> Res.string.desktop_release_single
                            AlbumReleaseType.EP -> Res.string.ep
                        },
                    ),
                    item.artists?.joinToString { it.name },
                    item.year?.toString(),
                )
            is ArtistItem -> listOf(item.subscriberCountText ?: item.monthlyListenerCountText)
            is PlaylistItem -> listOf(item.author?.name, item.songCountText)
        }
    return parts.filterNot { it.isNullOrBlank() }.joinToString(" • ")
}

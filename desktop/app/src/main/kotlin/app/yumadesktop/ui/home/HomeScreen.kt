/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.library.SpeedDialItem
import app.yumadesktop.library.toTrack
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.album
import app.yumadesktop.resources.artist
import app.yumadesktop.resources.desktop_song_count
import app.yumadesktop.resources.desktop_speed_dial_empty
import app.yumadesktop.resources.music_note
import app.yumadesktop.resources.queue_music
import app.yumadesktop.resources.speed_dial
import app.yumadesktop.ui.images.resizeThumbnail
import app.yumadesktop.ui.library.EmptyList
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.library.PinMenu
import app.yumadesktop.ui.library.SongMenu
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.LocalYumaColors
import coil3.compose.AsyncImage
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val TileCoverPx = 320

/** What a tile shows. */
private data class Tile(
    val title: String,
    val detail: String,
    val picture: String?,
    val icon: DrawableResource,
    val round: Boolean = false,
)

/** The home page. So far it holds speed dial; the feed comes later. */
@Composable
fun HomeScreen(
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
    onOpen: (Screen) -> Unit,
) {
    val library = LocalLibrary.current ?: return
    val items by remember(library) { library.speedDial.items }.collectAsState(null)
    val shown = items ?: return
    if (shown.isEmpty()) {
        EmptyList(Res.drawable.music_note, stringResource(Res.string.desktop_speed_dial_empty))
        return
    }
    // A click on a song plays the pinned songs from there.
    val songs = remember(shown) { shown.filterIsInstance<SpeedDialItem.OfSong>().map { it.song.toTrack() } }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 160.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize().testTag("speed-dial"),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                stringResource(Res.string.speed_dial),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        items(shown, key = { it.pin.encode() }) { item ->
            when (item) {
                is SpeedDialItem.OfSong -> {
                    val track = remember(item.song) { item.song.toTrack() }
                    val index = songs.indexOfFirst { it.id == track.id }
                    SongMenu(track) {
                        SpeedDialTile(
                            tile = Tile(track.title, track.artists, track.thumbnailUrl, Res.drawable.music_note),
                            playing = track.id == nowPlayingId,
                            onClick = { onPlay?.invoke(songs, index) },
                        )
                    }
                }
                is SpeedDialItem.OfAlbum ->
                    PinMenu(item.pin) {
                        val album = item.album
                        SpeedDialTile(
                            Tile(
                                album.title,
                                stringResource(Res.string.desktop_song_count, album.songCount),
                                album.thumbnailUrl,
                                Res.drawable.album,
                            ),
                            onClick = { onOpen(Screen.LibraryAlbum(album.id, album.title)) },
                        )
                    }
                is SpeedDialItem.OfArtist ->
                    PinMenu(item.pin) {
                        val artist = item.artist
                        SpeedDialTile(
                            Tile(
                                artist.artist.name,
                                stringResource(Res.string.desktop_song_count, artist.songCount),
                                artist.artist.thumbnailUrl,
                                Res.drawable.artist,
                                round = true,
                            ),
                            onClick = { onOpen(Screen.LibraryArtist(artist.id, artist.artist.name)) },
                        )
                    }
                is SpeedDialItem.OfPlaylist ->
                    PinMenu(item.pin) {
                        val playlist = item.playlist
                        SpeedDialTile(
                            Tile(
                                playlist.playlist.name,
                                stringResource(Res.string.desktop_song_count, playlist.songCount),
                                playlist.thumbnails.firstOrNull(),
                                Res.drawable.queue_music,
                            ),
                            onClick = { onOpen(Screen.Playlist(playlist.id, playlist.playlist.name)) },
                        )
                    }
            }
        }
    }
}

@Composable
private fun SpeedDialTile(
    tile: Tile,
    playing: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val secondary = LocalYumaColors.current.textSecondary
    val shape: Shape = if (tile.round) CircleShape else MaterialTheme.shapes.small

    Column(
        Modifier
            .clip(MaterialTheme.shapes.small)
            .background(if (hovered) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f) else Color.Transparent)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .testTag("speed-dial-tile")
            .padding(8.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(tile.icon), null, tint = secondary, modifier = Modifier.size(40.dp))
            if (!tile.picture.isNullOrBlank()) {
                AsyncImage(
                    model = remember(tile.picture) { resizeThumbnail(tile.picture, TileCoverPx) },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Text(
            tile.title,
            style = MaterialTheme.typography.bodyMedium,
            color = if (playing) MaterialTheme.colorScheme.primary else Color.Unspecified,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            tile.detail,
            style = MaterialTheme.typography.bodySmall,
            color = secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

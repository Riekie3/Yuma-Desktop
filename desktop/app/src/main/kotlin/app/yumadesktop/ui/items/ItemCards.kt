/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.items

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import app.yumadesktop.data.db.entities.Album
import app.yumadesktop.data.db.entities.Artist
import app.yumadesktop.data.db.entities.LocalItem
import app.yumadesktop.data.db.entities.Playlist
import app.yumadesktop.data.db.entities.Song
import app.yumadesktop.library.SpeedDialPin
import app.yumadesktop.library.SpeedDialPinType
import app.yumadesktop.library.toTrack
import app.yumadesktop.player.toTrack
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.album
import app.yumadesktop.resources.artist
import app.yumadesktop.resources.block_artist
import app.yumadesktop.resources.desktop_song_count
import app.yumadesktop.resources.music_note
import app.yumadesktop.resources.queue_music
import app.yumadesktop.search.resultSubtitle
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.library.MenuAction
import app.yumadesktop.ui.library.PinMenu
import app.yumadesktop.ui.library.SongMenu
import app.yumadesktop.ui.library.YumaMenu
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.yds.Cover
import app.yumadesktop.ui.yds.YdsDimens
import app.yumadesktop.ui.yds.YdsGridItem
import app.yumadesktop.ui.yds.coverShape
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.stringResource

/**
 * A card for something on YouTube Music. A song plays (with the songs among [siblings]); the
 * rest open their page. Right-click for the menu.
 */
@Composable
fun YtItemCard(
    item: YTItem,
    siblings: List<YTItem> = listOf(item),
    modifier: Modifier = Modifier,
    width: Dp = YdsDimens.GridThumbnailHeight,
) {
    val actions = LocalPageActions.current
    val round = item is ArtistItem
    val placeholder =
        when (item) {
            is SongItem -> Res.drawable.music_note
            is AlbumItem -> Res.drawable.album
            is ArtistItem -> Res.drawable.artist
            is PlaylistItem -> Res.drawable.queue_music
        }
    val card: @Composable () -> Unit = {
        YdsGridItem(
            title = item.title,
            subtitle = resultSubtitle(item),
            modifier = modifier.testTag("card"),
            thumbnailWidth = width,
            onClick = { actions.activate(item, siblings) },
            onPlay = if (item is SongItem && actions.play != null) ({ actions.activate(item, siblings) }) else null,
        ) {
            Cover(
                item.thumbnail,
                width,
                shape = if (round) CircleShape else coverShape(radius = YdsDimens.GridThumbnailCornerRadius),
                placeholder = placeholder,
            )
        }
    }
    when (item) {
        is SongItem -> {
            val track = remember(item) { item.toTrack() }
            SongMenu(track, content = card)
        }
        is ArtistItem -> {
            val library = LocalLibrary.current
            if (library == null) {
                card()
            } else {
                val block = stringResource(Res.string.block_artist)
                YumaMenu({ listOf(MenuAction(block) { library.artistBlocks.block(item.id, item.title, item.thumbnail) }) }, card)
            }
        }
        else -> card()
    }
}

/** A card for something saved on this computer. Songs play from [songs]; the rest open. */
@Composable
fun LocalItemCard(
    item: LocalItem,
    songs: List<Song> = emptyList(),
    modifier: Modifier = Modifier,
    width: Dp = YdsDimens.GridThumbnailHeight,
) {
    val actions = LocalPageActions.current
    when (item) {
        is Song -> {
            val track = remember(item) { item.toTrack() }
            val list = songs.ifEmpty { listOf(item) }
            val play = {
                val tracks = list.map { it.toTrack() }
                actions.play?.invoke(tracks, tracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0))
                Unit
            }
            SongMenu(track) {
                CardOf(track.title, track.artists, track.thumbnailUrl, Res.drawable.music_note, false, modifier, width, play, play)
            }
        }
        is Album ->
            PinMenu(SpeedDialPin(SpeedDialPinType.ALBUM, item.id)) {
                CardOf(
                    item.title,
                    item.artists.joinToString { it.name },
                    item.thumbnailUrl,
                    Res.drawable.album,
                    false,
                    modifier,
                    width,
                    onClick = { actions.open(Screen.LibraryAlbum(item.id, item.title)) },
                )
            }
        is Artist ->
            PinMenu(SpeedDialPin(SpeedDialPinType.ARTIST, item.id)) {
                CardOf(
                    item.title,
                    stringResource(Res.string.desktop_song_count, item.songCount),
                    item.thumbnailUrl,
                    Res.drawable.artist,
                    true,
                    modifier,
                    width,
                    onClick = { actions.open(Screen.LibraryArtist(item.id, item.title)) },
                )
            }
        is Playlist ->
            PinMenu(SpeedDialPin(SpeedDialPinType.PLAYLIST, item.id)) {
                CardOf(
                    item.title,
                    stringResource(Res.string.desktop_song_count, item.songCount),
                    item.thumbnails.firstOrNull(),
                    Res.drawable.queue_music,
                    false,
                    modifier,
                    width,
                    onClick = { actions.open(Screen.Playlist(item.id, item.title)) },
                )
            }
    }
}

@Composable
private fun CardOf(
    title: String,
    subtitle: String,
    picture: String?,
    placeholder: DrawableResource,
    round: Boolean,
    modifier: Modifier,
    width: Dp,
    onClick: () -> Unit,
    onPlay: (() -> Unit)? = null,
) {
    YdsGridItem(
        title = title,
        subtitle = subtitle,
        modifier = modifier.testTag("card"),
        thumbnailWidth = width,
        onClick = onClick,
        onPlay = onPlay,
    ) {
        Cover(
            picture,
            width,
            shape = if (round) CircleShape else coverShape(radius = YdsDimens.GridThumbnailCornerRadius),
            placeholder = placeholder,
        )
    }
}

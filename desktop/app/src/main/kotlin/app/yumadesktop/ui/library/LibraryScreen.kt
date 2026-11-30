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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.data.constants.AlbumSortType
import app.yumadesktop.data.constants.ArtistSortType
import app.yumadesktop.data.constants.PlaylistSortType
import app.yumadesktop.data.constants.SongSortType
import app.yumadesktop.library.SongFilter
import app.yumadesktop.library.SpeedDialPin
import app.yumadesktop.library.SpeedDialPinType
import app.yumadesktop.library.toTrack
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.add
import app.yumadesktop.resources.album
import app.yumadesktop.resources.albums
import app.yumadesktop.resources.artist
import app.yumadesktop.resources.artists
import app.yumadesktop.resources.create_playlist
import app.yumadesktop.resources.desktop_no_library_albums
import app.yumadesktop.resources.desktop_no_library_artists
import app.yumadesktop.resources.desktop_no_library_songs
import app.yumadesktop.resources.desktop_no_liked_songs
import app.yumadesktop.resources.desktop_no_playlists
import app.yumadesktop.resources.desktop_no_tagged_playlists
import app.yumadesktop.resources.desktop_song_count
import app.yumadesktop.resources.desktop_sort_song_count
import app.yumadesktop.resources.favorite_border
import app.yumadesktop.resources.filter_library
import app.yumadesktop.resources.filter_liked
import app.yumadesktop.resources.music_note
import app.yumadesktop.resources.playlists
import app.yumadesktop.resources.queue_music
import app.yumadesktop.resources.songs
import app.yumadesktop.resources.sort_by_artist
import app.yumadesktop.resources.sort_by_create_date
import app.yumadesktop.resources.sort_by_last_updated
import app.yumadesktop.resources.sort_by_name
import app.yumadesktop.resources.sort_by_play_time
import app.yumadesktop.settings.AlbumSortDescendingKey
import app.yumadesktop.settings.AlbumSortTypeKey
import app.yumadesktop.settings.ArtistSortDescendingKey
import app.yumadesktop.settings.ArtistSortTypeKey
import app.yumadesktop.settings.LibraryTabKey
import app.yumadesktop.settings.PlaylistSortDescendingKey
import app.yumadesktop.settings.PlaylistSortTypeKey
import app.yumadesktop.settings.SongFilterKey
import app.yumadesktop.settings.SongSortDescendingKey
import app.yumadesktop.settings.SongSortTypeKey
import app.yumadesktop.ui.shell.Screen
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

enum class LibraryTab { SONGS, ALBUMS, ARTISTS, PLAYLISTS }

private val LibraryTab.label: StringResource
    get() =
        when (this) {
            LibraryTab.SONGS -> Res.string.songs
            LibraryTab.ALBUMS -> Res.string.albums
            LibraryTab.ARTISTS -> Res.string.artists
            LibraryTab.PLAYLISTS -> Res.string.playlists
        }

/** The saved music: songs, albums, artists and playlists, each with its own sorting. */
@Composable
fun LibraryScreen(
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
    onOpen: (Screen) -> Unit,
) {
    val settings = LocalLibrary.current?.settings ?: return
    val scope = rememberCoroutineScope()
    val saved by
        remember(settings) {
            settings.data.map { values ->
                LibraryTab.entries.firstOrNull { it.name == values[LibraryTabKey] } ?: LibraryTab.SONGS
            }
        }.collectAsState(null)
    val tab = saved ?: return

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (choice in LibraryTab.entries) {
                Chip(stringResource(choice.label), tab == choice, "library-tab-${choice.name.lowercase()}") {
                    scope.launch { settings.set(LibraryTabKey, choice.name) }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        when (tab) {
            LibraryTab.SONGS -> Songs(nowPlayingId, onPlay)
            LibraryTab.ALBUMS -> Albums(onOpen)
            LibraryTab.ARTISTS -> Artists(onOpen)
            LibraryTab.PLAYLISTS -> Playlists(onOpen)
        }
    }
}

@Composable
private fun Chip(
    label: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag(testTag),
    )
}

/** The line above a list: filters on the left, sorting on the right. */
@Composable
private fun Controls(
    left: @Composable () -> Unit = {},
    right: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) { left() }
        right()
    }
}

@Composable
private fun Songs(
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
) {
    val library = LocalLibrary.current ?: return
    val settings = library.settings
    val scope = rememberCoroutineScope()
    val filter by
        remember(settings) {
            settings.data.map { saved ->
                SongFilter.entries.firstOrNull { it.name == saved[SongFilterKey] } ?: SongFilter.LIKED
            }
        }.collectAsState(null)
    val sort = settings.savedSort(SongSortTypeKey, SongSortDescendingKey, SongSortType.CREATE_DATE)
    val shownFilter = filter ?: return
    val shownSort = sort ?: return

    Controls(
        left = {
            for ((choice, label) in listOf(SongFilter.LIKED to Res.string.filter_liked, SongFilter.LIBRARY to Res.string.filter_library)) {
                Chip(stringResource(label), shownFilter == choice, "song-filter-${choice.name.lowercase()}") {
                    scope.launch { settings.set(SongFilterKey, choice.name) }
                }
            }
        },
    ) {
        SortControl(
            settings,
            SongSortTypeKey,
            SongSortDescendingKey,
            shownSort,
            listOf(
                SongSortType.CREATE_DATE to stringResource(Res.string.sort_by_create_date),
                SongSortType.NAME to stringResource(Res.string.sort_by_name),
                SongSortType.ARTIST to stringResource(Res.string.sort_by_artist),
                SongSortType.PLAY_TIME to stringResource(Res.string.sort_by_play_time),
            ),
        )
    }

    val songs by
        remember(library, shownFilter, shownSort) {
            library.browse.songs(shownFilter, shownSort.type, shownSort.descending)
        }.collectAsState(null)
    val saved = songs ?: return
    if (saved.isEmpty()) {
        if (shownFilter == SongFilter.LIKED) {
            EmptyList(Res.drawable.favorite_border, stringResource(Res.string.desktop_no_liked_songs))
        } else {
            EmptyList(Res.drawable.music_note, stringResource(Res.string.desktop_no_library_songs))
        }
        return
    }
    val tracks = remember(saved) { saved.map { it.toTrack() } }
    SongList(tracks, nowPlayingId, onPlay, remember(shownFilter, shownSort) { LazyListState() })
}

/** A list of saved songs; a click plays the list from there. */
@Composable
fun SongList(
    tracks: List<Track>,
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
    state: LazyListState = remember { LazyListState() },
) {
    ListWithScrollbar("song-list", state) {
        itemsIndexed(tracks, key = { _, track -> track.id }) { index, track ->
            TrackRow(
                track = track,
                playing = track.id == nowPlayingId,
                onClick = onPlay?.let { start -> { start(tracks, index) } },
                testTag = "library-song",
            )
        }
    }
}

@Composable
private fun Albums(onOpen: (Screen) -> Unit) {
    val library = LocalLibrary.current ?: return
    val sort = library.settings.savedSort(AlbumSortTypeKey, AlbumSortDescendingKey, AlbumSortType.CREATE_DATE) ?: return
    Controls {
        SortControl(
            library.settings,
            AlbumSortTypeKey,
            AlbumSortDescendingKey,
            sort,
            listOf(
                AlbumSortType.CREATE_DATE to stringResource(Res.string.sort_by_create_date),
                AlbumSortType.NAME to stringResource(Res.string.sort_by_name),
                AlbumSortType.SONG_COUNT to stringResource(Res.string.desktop_sort_song_count),
                AlbumSortType.PLAY_TIME to stringResource(Res.string.sort_by_play_time),
            ),
        )
    }
    val albums by remember(library, sort) { library.browse.albums(sort.type, sort.descending) }.collectAsState(null)
    val saved = albums ?: return
    if (saved.isEmpty()) {
        EmptyList(Res.drawable.album, stringResource(Res.string.desktop_no_library_albums))
        return
    }
    ListWithScrollbar("album-list", remember(sort) { LazyListState() }) {
        items(saved, key = { it.id }) { album ->
            PinMenu(SpeedDialPin(SpeedDialPinType.ALBUM, album.id)) {
                CollectionRow(
                    title = album.title,
                    detail = stringResource(Res.string.desktop_song_count, album.songCount),
                    picture = album.thumbnailUrl,
                    icon = Res.drawable.album,
                    testTag = "album-row",
                    onClick = { onOpen(Screen.LibraryAlbum(album.id, album.title)) },
                )
            }
        }
    }
}

@Composable
private fun Artists(onOpen: (Screen) -> Unit) {
    val library = LocalLibrary.current ?: return
    val sort = library.settings.savedSort(ArtistSortTypeKey, ArtistSortDescendingKey, ArtistSortType.CREATE_DATE) ?: return
    Controls {
        SortControl(
            library.settings,
            ArtistSortTypeKey,
            ArtistSortDescendingKey,
            sort,
            listOf(
                ArtistSortType.CREATE_DATE to stringResource(Res.string.sort_by_create_date),
                ArtistSortType.NAME to stringResource(Res.string.sort_by_name),
                ArtistSortType.SONG_COUNT to stringResource(Res.string.desktop_sort_song_count),
                ArtistSortType.PLAY_TIME to stringResource(Res.string.sort_by_play_time),
            ),
        )
    }
    val artists by remember(library, sort) { library.browse.artists(sort.type, sort.descending) }.collectAsState(null)
    val saved = artists ?: return
    if (saved.isEmpty()) {
        EmptyList(Res.drawable.artist, stringResource(Res.string.desktop_no_library_artists))
        return
    }
    ListWithScrollbar("artist-list", remember(sort) { LazyListState() }) {
        items(saved, key = { it.id }) { artist ->
            PinMenu(SpeedDialPin(SpeedDialPinType.ARTIST, artist.id)) {
                CollectionRow(
                    title = artist.artist.name,
                    detail = stringResource(Res.string.desktop_song_count, artist.songCount),
                    picture = artist.artist.thumbnailUrl,
                    icon = Res.drawable.artist,
                    testTag = "artist-row",
                    onClick = { onOpen(Screen.LibraryArtist(artist.id, artist.artist.name)) },
                    round = true,
                )
            }
        }
    }
}

@Composable
private fun Playlists(onOpen: (Screen) -> Unit) {
    val library = LocalLibrary.current ?: return
    val sort =
        library.settings.savedSort(PlaylistSortTypeKey, PlaylistSortDescendingKey, PlaylistSortType.CREATE_DATE) ?: return
    var creating by remember { mutableStateOf(false) }

    Controls(
        left = {
            Button(
                onClick = { creating = true },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("playlist-create"),
            ) {
                Icon(painterResource(Res.drawable.add), null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(Res.string.create_playlist))
            }
        },
    ) {
        SortControl(
            library.settings,
            PlaylistSortTypeKey,
            PlaylistSortDescendingKey,
            sort,
            listOf(
                PlaylistSortType.CREATE_DATE to stringResource(Res.string.sort_by_create_date),
                PlaylistSortType.NAME to stringResource(Res.string.sort_by_name),
                PlaylistSortType.SONG_COUNT to stringResource(Res.string.desktop_sort_song_count),
                PlaylistSortType.LAST_UPDATED to stringResource(Res.string.sort_by_last_updated),
            ),
        )
    }
    val tags by remember(library) { library.tags.tags }.collectAsState(emptyList())
    // Remembered while other pages are visited. A tag that was deleted no longer counts.
    var chosen by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val filtering = chosen.filter { id -> tags.any { it.id == id } }
    if (tags.isNotEmpty()) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(tags, key = { it.id }) { tag ->
                TagChip(tag, selected = tag.id in filtering, testTag = "tag-filter") {
                    chosen = if (tag.id in filtering) filtering - tag.id else filtering + tag.id
                }
            }
        }
    }

    val playlists by remember(library, sort) { library.playlists.all(sort.type, sort.descending) }.collectAsState(null)
    val tagged by remember(library, filtering) { library.tags.playlistsWithAny(filtering) }.collectAsState(null)
    val all = playlists ?: return
    // With tags chosen: the playlists that have at least one of them.
    val saved = if (filtering.isEmpty()) all else tagged?.let { ids -> all.filter { it.id in ids } } ?: return
    if (saved.isEmpty()) {
        val message = if (filtering.isEmpty()) Res.string.desktop_no_playlists else Res.string.desktop_no_tagged_playlists
        EmptyList(Res.drawable.queue_music, stringResource(message))
    } else {
        ListWithScrollbar("library-list", remember(sort, filtering) { LazyListState() }) {
            items(saved, key = { it.id }) { playlist ->
                PinMenu(SpeedDialPin(SpeedDialPinType.PLAYLIST, playlist.id)) {
                    PlaylistRow(playlist) { onOpen(Screen.Playlist(playlist.id, playlist.playlist.name)) }
                }
            }
        }
    }

    if (creating) CreatePlaylistDialog(onDismiss = { creating = false })
}

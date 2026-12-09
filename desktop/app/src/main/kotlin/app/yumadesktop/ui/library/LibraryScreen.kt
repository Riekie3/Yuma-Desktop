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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import app.yumadesktop.data.constants.AlbumSortType
import app.yumadesktop.data.constants.ArtistSortType
import app.yumadesktop.data.constants.SongSortType
import app.yumadesktop.library.CollectionFilter
import app.yumadesktop.library.SongFilter
import app.yumadesktop.library.toTrack
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.album
import app.yumadesktop.resources.albums
import app.yumadesktop.resources.artist
import app.yumadesktop.resources.artists
import app.yumadesktop.resources.filter_downloaded
import app.yumadesktop.resources.desktop_no_library_albums
import app.yumadesktop.resources.desktop_no_library_artists
import app.yumadesktop.resources.desktop_no_library_songs
import app.yumadesktop.resources.desktop_no_liked_songs
import app.yumadesktop.resources.desktop_no_saved_albums
import app.yumadesktop.resources.desktop_no_subscriptions
import app.yumadesktop.resources.desktop_song_count
import app.yumadesktop.resources.desktop_sort_song_count
import app.yumadesktop.resources.favorite_border
import app.yumadesktop.resources.filter_library
import app.yumadesktop.resources.filter_liked
import app.yumadesktop.resources.grid_view
import app.yumadesktop.resources.list
import app.yumadesktop.resources.list_view
import app.yumadesktop.resources.music_note
import app.yumadesktop.resources.playlists
import app.yumadesktop.resources.songs
import app.yumadesktop.resources.sort_by_artist
import app.yumadesktop.resources.sort_by_create_date
import app.yumadesktop.resources.sort_by_name
import app.yumadesktop.resources.sort_by_play_time
import app.yumadesktop.settings.AlbumFilterKey
import app.yumadesktop.settings.AlbumSortDescendingKey
import app.yumadesktop.settings.AlbumSortTypeKey
import app.yumadesktop.settings.AlbumViewTypeKey
import app.yumadesktop.settings.ArtistFilterKey
import app.yumadesktop.settings.ArtistSortDescendingKey
import app.yumadesktop.settings.ArtistSortTypeKey
import app.yumadesktop.settings.ArtistViewTypeKey
import app.yumadesktop.settings.LibraryTabKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.SongFilterKey
import app.yumadesktop.settings.SongSortDescendingKey
import app.yumadesktop.settings.SongSortTypeKey
import app.yumadesktop.sync.SyncController
import app.yumadesktop.ui.items.LibraryAlbumMenu
import app.yumadesktop.ui.items.LocalItemMenu
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

enum class LibraryTab { SONGS, ALBUMS, ARTISTS, PLAYLISTS, DOWNLOADED }

private val LibraryTab.label: StringResource
    get() =
        when (this) {
            LibraryTab.SONGS -> Res.string.songs
            LibraryTab.ALBUMS -> Res.string.albums
            LibraryTab.ARTISTS -> Res.string.artists
            LibraryTab.PLAYLISTS -> Res.string.playlists
            LibraryTab.DOWNLOADED -> Res.string.filter_downloaded
        }

/** The saved music: songs, albums, artists and playlists, each with its own sorting. */
@Composable
fun LibraryScreen(
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
    onOpen: (Screen) -> Unit,
    sync: SyncController? = null,
    youTube: YouTubeSession? = null,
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
            // Without a download service (some tests) there is nothing to list.
            val tabs = LibraryTab.entries.filter { it != LibraryTab.DOWNLOADED || LocalDownloads.current != null }
            for (choice in tabs) {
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
            LibraryTab.PLAYLISTS -> PlaylistsTab(onOpen, sync, youTube)
            LibraryTab.DOWNLOADED -> DownloadsList(nowPlayingId, onPlay)
        }
    }
}

@Composable
internal fun Chip(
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
internal fun Controls(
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

/** The view of a list (rows or cards), saved under [key]. Null until it has been read. */
@Composable
internal fun savedView(
    settings: SettingsStore,
    key: Preferences.Key<String>,
    default: LibraryViewType,
): LibraryViewType? {
    val view by
        remember(settings, key) {
            settings.data.map { saved -> LibraryViewType.entries.firstOrNull { it.name == saved[key] } ?: default }
        }.collectAsState(null)
    return view
}

/** Switches between rows and cards. */
@Composable
internal fun ViewButton(
    settings: SettingsStore,
    key: Preferences.Key<String>,
    view: LibraryViewType,
) {
    val scope = rememberCoroutineScope()
    val other = if (view == LibraryViewType.LIST) LibraryViewType.GRID else LibraryViewType.LIST
    HeaderIcon(
        if (other == LibraryViewType.GRID) Res.drawable.grid_view else Res.drawable.list,
        stringResource(if (other == LibraryViewType.GRID) Res.string.grid_view else Res.string.list_view),
        "view-toggle",
    ) {
        scope.launch { settings.set(key, other.name) }
    }
}

/** The filter of the Albums or Artists tab, saved under [key]. */
@Composable
private fun savedFilter(
    settings: SettingsStore,
    key: Preferences.Key<String>,
): CollectionFilter? {
    val filter by
        remember(settings, key) {
            settings.data.map { saved ->
                CollectionFilter.entries.firstOrNull { it.name == saved[key] } ?: CollectionFilter.LIBRARY
            }
        }.collectAsState(null)
    return filter
}

/** "Library" (everything the saved songs come from) or "Liked" (saved albums, subscriptions). */
@Composable
private fun FilterChips(
    settings: SettingsStore,
    key: Preferences.Key<String>,
    filter: CollectionFilter,
    testTag: String,
) {
    val scope = rememberCoroutineScope()
    for ((choice, label) in listOf(CollectionFilter.LIBRARY to Res.string.filter_library, CollectionFilter.LIKED to Res.string.filter_liked)) {
        Chip(stringResource(label), filter == choice, "$testTag-${choice.name.lowercase()}") {
            scope.launch { settings.set(key, choice.name) }
        }
    }
}

@Composable
private fun Albums(onOpen: (Screen) -> Unit) {
    val library = LocalLibrary.current ?: return
    val settings = library.settings
    val sort = settings.savedSort(AlbumSortTypeKey, AlbumSortDescendingKey, AlbumSortType.CREATE_DATE)
    val filter = savedFilter(settings, AlbumFilterKey)
    val view = savedView(settings, AlbumViewTypeKey, LibraryViewType.LIST)
    if (sort == null || filter == null || view == null) return
    Controls(left = { FilterChips(settings, AlbumFilterKey, filter, "album-filter") }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SortControl(
                settings,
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
            ViewButton(settings, AlbumViewTypeKey, view)
        }
    }
    val albums by
        remember(library, filter, sort) { library.browse.albums(sort.type, sort.descending, filter) }.collectAsState(null)
    val saved = albums ?: return
    if (saved.isEmpty()) {
        val message =
            if (filter == CollectionFilter.LIKED) Res.string.desktop_no_saved_albums else Res.string.desktop_no_library_albums
        EmptyList(Res.drawable.album, stringResource(message))
        return
    }
    val lines =
        saved.map { album ->
            LibraryLine.Entry(
                key = album.id,
                title = album.title,
                detail = stringResource(Res.string.desktop_song_count, album.songCount),
                picture = album.thumbnailUrl,
                icon = Res.drawable.album,
                testTag = "album-row",
                onClick = { onOpen(Screen.LibraryAlbum(album.id, album.title)) },
                menu = { content -> LibraryAlbumMenu(album, content) },
            )
        }
    LibraryItems("album-list", view, lines)
}

@Composable
private fun Artists(onOpen: (Screen) -> Unit) {
    val library = LocalLibrary.current ?: return
    val settings = library.settings
    val sort = settings.savedSort(ArtistSortTypeKey, ArtistSortDescendingKey, ArtistSortType.CREATE_DATE)
    val filter = savedFilter(settings, ArtistFilterKey)
    val view = savedView(settings, ArtistViewTypeKey, LibraryViewType.LIST)
    if (sort == null || filter == null || view == null) return
    Controls(left = { FilterChips(settings, ArtistFilterKey, filter, "artist-filter") }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SortControl(
                settings,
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
            ViewButton(settings, ArtistViewTypeKey, view)
        }
    }
    val artists by
        remember(library, filter, sort) { library.browse.artists(sort.type, sort.descending, filter) }.collectAsState(null)
    val saved = artists ?: return
    if (saved.isEmpty()) {
        val message =
            if (filter == CollectionFilter.LIKED) Res.string.desktop_no_subscriptions else Res.string.desktop_no_library_artists
        EmptyList(Res.drawable.artist, stringResource(message))
        return
    }
    val lines =
        saved.map { artist ->
            LibraryLine.Entry(
                key = artist.id,
                title = artist.artist.name,
                detail = stringResource(Res.string.desktop_song_count, artist.songCount),
                picture = artist.artist.thumbnailUrl,
                icon = Res.drawable.artist,
                testTag = "artist-row",
                onClick = { onOpen(Screen.LibraryArtist(artist.id, artist.artist.name)) },
                round = true,
                menu = { content -> LocalItemMenu(artist, content = content) },
            )
        }
    LibraryItems("artist-list", view, lines)
}

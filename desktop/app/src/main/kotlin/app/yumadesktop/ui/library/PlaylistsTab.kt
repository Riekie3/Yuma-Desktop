/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import app.yumadesktop.resources.disliked_songs
import app.yumadesktop.resources.thumb_down
import app.yumadesktop.ui.settings.SettingsPage
import app.yumadesktop.ui.shell.LocalShellState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import app.yumadesktop.data.constants.PlaylistSortType
import app.yumadesktop.data.constants.SongSortType
import app.yumadesktop.data.db.entities.Playlist
import app.yumadesktop.library.AutoPlaylistKind
import app.yumadesktop.library.SongFilter
import app.yumadesktop.library.TopPeriod
import app.yumadesktop.online.Load
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.add
import app.yumadesktop.resources.create_playlist
import app.yumadesktop.resources.desktop_load_failed
import app.yumadesktop.resources.desktop_no_playlists
import app.yumadesktop.resources.desktop_no_synced_playlists
import app.yumadesktop.resources.desktop_no_tagged_playlists
import app.yumadesktop.resources.desktop_open_settings
import app.yumadesktop.resources.desktop_song_count
import app.yumadesktop.resources.desktop_sort_song_count
import app.yumadesktop.resources.desktop_source_this_pc
import app.yumadesktop.resources.desktop_source_ytm
import app.yumadesktop.resources.desktop_spotify_sign_in
import app.yumadesktop.resources.desktop_sync_now
import app.yumadesktop.resources.desktop_ytm_sign_in
import app.yumadesktop.resources.favorite
import app.yumadesktop.resources.filter_all
import app.yumadesktop.resources.liked_songs
import app.yumadesktop.resources.manage_tags
import app.yumadesktop.resources.my_top
import app.yumadesktop.resources.queue_music
import app.yumadesktop.resources.retry
import app.yumadesktop.resources.sort_by_create_date
import app.yumadesktop.resources.sort_by_last_updated
import app.yumadesktop.resources.sort_by_name
import app.yumadesktop.resources.spotify_integration
import app.yumadesktop.resources.spotify_liked_songs
import app.yumadesktop.resources.sync
import app.yumadesktop.resources.trending_up
import app.yumadesktop.settings.PlaylistSortDescendingKey
import app.yumadesktop.settings.PlaylistSortTypeKey
import app.yumadesktop.settings.PlaylistSourceKey
import app.yumadesktop.settings.PlaylistViewTypeKey
import app.yumadesktop.spotify.SPOTIFY_LIKED_ID
import app.yumadesktop.spotify.SpotifyPlaylistSummary
import app.yumadesktop.spotify.SpotifyState
import app.yumadesktop.sync.SyncController
import app.yumadesktop.ui.items.LocalItemMenu
import app.yumadesktop.ui.items.LocalOnline
import app.yumadesktop.ui.items.linkChoice
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Whose playlists the Playlists tab shows. */
enum class PlaylistSource { ALL, DEVICE, YOUTUBE, SPOTIFY }

private val PlaylistSource.label: StringResource
    get() =
        when (this) {
            PlaylistSource.ALL -> Res.string.filter_all
            PlaylistSource.DEVICE -> Res.string.desktop_source_this_pc
            PlaylistSource.YOUTUBE -> Res.string.desktop_source_ytm
            PlaylistSource.SPOTIFY -> Res.string.spotify_integration
        }

/** The account's Spotify playlists, as far as they have been read. */
private sealed interface SpotifyPart {
    data object SignedOut : SpotifyPart

    data object Loading : SpotifyPart

    class Failed(
        val retry: () -> Unit,
    ) : SpotifyPart

    class Ready(
        val playlists: List<SpotifyPlaylistSummary>,
    ) : SpotifyPart
}

/**
 * The Playlists tab: the liked and most played songs, the playlists kept on this computer
 * (made here, or from YouTube Music) and the ones of the Spotify account.
 */
@Composable
internal fun PlaylistsTab(
    onOpen: (Screen) -> Unit,
    sync: SyncController?,
    youTube: YouTubeSession?,
) {
    val library = LocalLibrary.current ?: return
    val settings = library.settings
    val scope = rememberCoroutineScope()
    val savedSource by
        remember(settings) {
            settings.data.map { saved ->
                PlaylistSource.entries.firstOrNull { it.name == saved[PlaylistSourceKey] } ?: PlaylistSource.ALL
            }
        }.collectAsState(null)
    val view = savedView(settings, PlaylistViewTypeKey, LibraryViewType.LIST)
    val sort = settings.savedSort(PlaylistSortTypeKey, PlaylistSortDescendingKey, PlaylistSortType.CREATE_DATE)
    val source = savedSource ?: return
    if (view == null || sort == null) return
    var creating by remember { mutableStateOf(false) }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (choice in PlaylistSource.entries) {
            Chip(stringResource(choice.label), source == choice, "playlist-source-${choice.name.lowercase()}") {
                scope.launch { settings.set(PlaylistSourceKey, choice.name) }
            }
        }
    }
    Controls(
        left = {
            if (source != PlaylistSource.SPOTIFY) {
                Button(
                    onClick = { creating = true },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("playlist-create"),
                ) {
                    Icon(painterResource(Res.drawable.add), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(Res.string.create_playlist))
                }
            }
            if (source == PlaylistSource.YOUTUBE && sync != null && youTube != null) SyncButton(sync, youTube)
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (source != PlaylistSource.SPOTIFY) {
                SortControl(
                    settings,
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
            ViewButton(settings, PlaylistViewTypeKey, view)
        }
    }

    // Tags are given to the playlists kept here, so Spotify has none.
    var chosen by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var managing by remember { mutableStateOf(false) }
    val tags by remember(library) { library.tags.tags }.collectAsState(emptyList())
    val filtering = if (source == PlaylistSource.SPOTIFY) emptyList() else chosen.filter { id -> tags.any { it.id == id } }
    if (source != PlaylistSource.SPOTIFY) {
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(tags, key = { it.id }) { tag ->
                    TagChip(tag, selected = tag.id in filtering, testTag = "tag-filter") {
                        chosen = if (tag.id in filtering) filtering - tag.id else filtering + tag.id
                    }
                }
            }
            TextButton(
                onClick = { managing = true },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("tags-manage"),
            ) { Text(stringResource(Res.string.manage_tags)) }
        }
    }

    val playlists by remember(library, sort) { library.playlists.all(sort.type, sort.descending) }.collectAsState(null)
    val tagged by remember(library, filtering) { library.tags.playlistsWithAny(filtering) }.collectAsState(null)
    val all = playlists
    // With tags chosen: the playlists that have at least one of them.
    val shown =
        if (filtering.isEmpty()) all else tagged?.let { ids -> all?.filter { it.id in ids } }
    val spotify =
        if (source == PlaylistSource.SPOTIFY || source == PlaylistSource.ALL && filtering.isEmpty()) spotifyPart() else null

    if (shown != null) {
        val lines = mutableListOf<LibraryLine>()
        if (source == PlaylistSource.ALL && filtering.isEmpty()) lines += autoPlaylists(onOpen)
        val mine =
            when (source) {
                PlaylistSource.ALL -> shown
                PlaylistSource.DEVICE -> shown.filter { it.playlist.browseId == null }
                PlaylistSource.YOUTUBE -> shown.filter { it.playlist.browseId != null }
                PlaylistSource.SPOTIFY -> emptyList()
            }
        for (playlist in mine) lines += playlistLine(playlist, onOpen)
        if (spotify is SpotifyPart.Ready) {
            if (source == PlaylistSource.ALL) {
                lines += LibraryLine.Title("title-spotify", stringResource(Res.string.spotify_integration))
            }
            lines += spotifyLines(spotify.playlists, onOpen)
        }
        when {
            source == PlaylistSource.SPOTIFY && spotify != null && spotify !is SpotifyPart.Ready -> SpotifyMissing(spotify, onOpen)
            lines.isNotEmpty() -> LibraryItems("library-list", view, lines)
            filtering.isNotEmpty() ->
                EmptyList(Res.drawable.queue_music, stringResource(Res.string.desktop_no_tagged_playlists))
            source == PlaylistSource.YOUTUBE -> YouTubeMissing(youTube, onOpen)
            else -> EmptyList(Res.drawable.queue_music, stringResource(Res.string.desktop_no_playlists))
        }
    }

    if (creating) CreatePlaylistDialog(onDismiss = { creating = false })
    if (managing) ManageTagsDialog(playlistId = null, onDismiss = { managing = false })
}

/** The lists the app makes itself. */
@Composable
private fun autoPlaylists(onOpen: (Screen) -> Unit): List<LibraryLine> {
    val library = LocalLibrary.current ?: return emptyList()
    val liked by
        remember(library) {
            library.browse.songs(SongFilter.LIKED, SongSortType.CREATE_DATE, true)
        }.collectAsState(emptyList())
    val top by remember(library) { library.browse.topSongs(TopPeriod.ALL_TIME) }.collectAsState(emptyList())
    val likedTitle = stringResource(Res.string.liked_songs)
    val topTitle = stringResource(Res.string.my_top)
    val disliked by library.dislikes.ids.collectAsState()
    val dislikedTitle = stringResource(Res.string.disliked_songs)
    return listOf(
        LibraryLine.Entry(
            key = "auto-liked",
            title = likedTitle,
            detail = stringResource(Res.string.desktop_song_count, liked.size),
            picture = null,
            icon = Res.drawable.favorite,
            testTag = "auto-liked",
            onClick = { onOpen(Screen.AutoPlaylist(AutoPlaylistKind.LIKED)) },
        ),
        LibraryLine.Entry(
            key = "auto-top",
            title = topTitle,
            detail = stringResource(Res.string.desktop_song_count, top.size),
            picture = null,
            icon = Res.drawable.trending_up,
            testTag = "auto-top",
            onClick = { onOpen(Screen.AutoPlaylist(AutoPlaylistKind.TOP)) },
        ),
        LibraryLine.Entry(
            key = "auto-disliked",
            title = dislikedTitle,
            detail = stringResource(Res.string.desktop_song_count, disliked.size),
            picture = null,
            icon = Res.drawable.thumb_down,
            testTag = "auto-disliked",
            onClick = { onOpen(Screen.AutoPlaylist(AutoPlaylistKind.DISLIKED)) },
        ),
    )
}

@Composable
private fun playlistLine(
    playlist: Playlist,
    onOpen: (Screen) -> Unit,
): LibraryLine {
    val youTube = stringResource(Res.string.desktop_source_ytm)
    val count = stringResource(Res.string.desktop_song_count, playlist.songCount)
    return LibraryLine.Entry(
        key = playlist.id,
        title = playlist.playlist.name,
        detail = if (playlist.playlist.browseId == null) count else "$count • $youTube",
        picture = playlist.thumbnails.firstOrNull(),
        icon = Res.drawable.queue_music,
        testTag = "playlist-row",
        onClick = { onOpen(Screen.Playlist(playlist.id, playlist.playlist.name)) },
        menu = { content -> LocalItemMenu(playlist, content = content) },
    )
}

@Composable
private fun spotifyLines(
    playlists: List<SpotifyPlaylistSummary>,
    onOpen: (Screen) -> Unit,
): List<LibraryLine> {
    val likedTitle = stringResource(Res.string.spotify_liked_songs)
    val spotify = stringResource(Res.string.spotify_integration)
    val liked =
        LibraryLine.Entry(
            key = "spotify-liked",
            title = likedTitle,
            detail = spotify,
            picture = null,
            icon = Res.drawable.favorite,
            testTag = "spotify-liked",
            onClick = { onOpen(Screen.SpotifyPlaylist(SPOTIFY_LIKED_ID, likedTitle)) },
        )
    return listOf(liked) +
        playlists.map { playlist ->
            val count = playlist.trackCount?.let { stringResource(Res.string.desktop_song_count, it) }
            LibraryLine.Entry(
                key = "spotify-${playlist.id}",
                title = playlist.name,
                detail = listOfNotNull(count, playlist.owner).joinToString(" • "),
                picture = playlist.imageUrl,
                icon = Res.drawable.queue_music,
                testTag = "spotify-playlist-row",
                onClick = { onOpen(Screen.SpotifyPlaylist(playlist.id, playlist.name)) },
                menu = { content ->
                    val link = linkChoice("https://open.spotify.com/playlist/${playlist.id}")
                    YumaMenu({ link }, content)
                },
            )
        }
}

/** Reads the Spotify playlists when someone is signed in. */
@Composable
private fun spotifyPart(): SpotifyPart {
    val online = LocalOnline.current
    val spotify = online?.spotify ?: return SpotifyPart.SignedOut
    LaunchedEffect(spotify) { spotify.load() }
    val state by spotify.state.collectAsState()
    val signedIn =
        when (val now = state) {
            SpotifyState.Unknown -> return SpotifyPart.Loading
            SpotifyState.SignedOut -> return SpotifyPart.SignedOut
            is SpotifyState.SignedIn -> now
        }
    val loader =
        remember(online, signedIn.profile) {
            online.pages.page("spotify-library:${signedIn.profile.hashCode()}") { spotify.playlists().getOrThrow() }
        }
    val read by loader.state.collectAsState()
    return when (val now = read) {
        is Load.Loading -> SpotifyPart.Loading
        is Load.Failed -> SpotifyPart.Failed(loader::load)
        is Load.Ready -> SpotifyPart.Ready(now.value)
    }
}

@Composable
private fun SpotifyMissing(
    part: SpotifyPart,
    onOpen: (Screen) -> Unit,
) {
    when (part) {
        SpotifyPart.Loading ->
            CircularProgressIndicator(Modifier.size(28.dp).testTag("spotify-loading"))
        SpotifyPart.SignedOut -> SignInHint(Res.string.desktop_spotify_sign_in, SettingsPage.INTEGRATIONS, onOpen)
        is SpotifyPart.Failed ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("spotify-failed")) {
                Text(stringResource(Res.string.desktop_load_failed), style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = part.retry) { Text(stringResource(Res.string.retry)) }
            }
        is SpotifyPart.Ready -> Unit
    }
}

@Composable
private fun YouTubeMissing(
    youTube: YouTubeSession?,
    onOpen: (Screen) -> Unit,
) {
    val signedIn = youTube != null && youTube.savedAccounts.collectAsState().value.any { it.isActive }
    if (signedIn) {
        EmptyList(Res.drawable.queue_music, stringResource(Res.string.desktop_no_synced_playlists))
    } else {
        SignInHint(Res.string.desktop_ytm_sign_in, SettingsPage.ACCOUNTS, onOpen)
    }
}

/** "Sign in in Settings", with the way there. */
@Composable
private fun SignInHint(
    text: StringResource,
    page: SettingsPage,
    onOpen: (Screen) -> Unit,
) {
    val shell = LocalShellState.current
    Row(Modifier.testTag("sign-in-hint"), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(12.dp))
        OutlinedButton(
            onClick = {
                shell?.wantedSettingsPage = page
                onOpen(Screen.Settings)
            },
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("sign-in-settings"),
        ) { Text(stringResource(Res.string.desktop_open_settings)) }
    }
}

/** "Sync now" for the signed-in YouTube Music account. */
@Composable
private fun SyncButton(
    sync: SyncController,
    youTube: YouTubeSession,
) {
    val accounts by youTube.savedAccounts.collectAsState()
    if (accounts.none { it.isActive }) return
    val state by sync.state.collectAsState()
    val running = state is SyncController.State.Running
    OutlinedButton(
        onClick = sync::syncNow,
        enabled = !running,
        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("library-sync"),
    ) {
        if (running) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        } else {
            Icon(painterResource(Res.drawable.sync), null, Modifier.size(18.dp))
        }
        Spacer(Modifier.width(6.dp))
        Text(stringResource(Res.string.desktop_sync_now))
    }
}

/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/playlist/
 * OnlinePlaylistScreen.kt and OnlinePlaylistViewModel.kt @ 525b6cf. Desktop: an own playlist is
 * edited on its page in the library, which sends the changes to YouTube Music.
 */
package app.yumadesktop.ui.online

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.library.ContentFilter
import app.yumadesktop.online.OnlineApi
import app.yumadesktop.online.PageLoader
import app.yumadesktop.platform.Log
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.player.toTrack
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.add
import app.yumadesktop.resources.check
import app.yumadesktop.resources.desktop_edit_playlist
import app.yumadesktop.resources.desktop_loading_all
import app.yumadesktop.resources.desktop_save_to_library
import app.yumadesktop.resources.desktop_saved_to_library
import app.yumadesktop.resources.edit
import app.yumadesktop.resources.play
import app.yumadesktop.resources.play_all
import app.yumadesktop.resources.queue_music
import app.yumadesktop.resources.radio
import app.yumadesktop.resources.shuffle
import app.yumadesktop.ui.items.CopyLinkButton
import app.yumadesktop.ui.items.LocalOnline
import app.yumadesktop.ui.items.LocalPageActions
import app.yumadesktop.ui.items.OnlinePage
import app.yumadesktop.ui.items.PageButton
import app.yumadesktop.ui.items.PageButtons
import app.yumadesktop.ui.items.pageFilter
import app.yumadesktop.ui.library.DownloadAllButtons
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.library.TrackRow
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.LocalYumaColors
import app.yumadesktop.ui.yds.Cover
import app.yumadesktop.ui.yds.coverShape
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import re.muwmix.yuma.innertube.models.PlaylistItem
import re.muwmix.yuma.innertube.models.SongItem
import org.jetbrains.compose.resources.stringResource

/** A playlist with the songs read so far, and where the next ones are. */
data class PlaylistData(
    val playlist: PlaylistItem,
    val songs: List<SongItem>,
    val continuation: String?,
)

/** A list that reads more pages than this is given up on. */
private const val MAX_PAGES = 200

/** How many songs YouTube Music says the playlist has, when it says. */
internal fun PlaylistItem.songCount(): Int? =
    songCountText?.let { text -> Regex("\\d[\\d,.]*").find(text)?.value?.filter(Char::isDigit)?.toIntOrNull() }

/**
 * Where to go on from, if anywhere. Once every song the playlist says it has is here, a further
 * page would only hold YouTube's suggestions, which are not part of the playlist.
 */
internal fun nextPage(
    playlist: PlaylistItem,
    read: Int,
    continuation: String?,
): String? {
    val count = playlist.songCount()
    return continuation.takeIf { count == null || read < count }
}

/** An entry of a playlist: the same song may be in it twice, as two entries. */
private val SongItem.entry: String get() = setVideoId ?: id

/** The page after the ones in [data]; a page without anything new ends the list. */
private suspend fun OnlineApi.nextOf(data: PlaylistData): PlaylistData {
    val next = data.continuation ?: return data
    val page = playlistMore(next, data.playlist.id)
    val known = data.songs.mapTo(HashSet()) { it.entry }
    val songs = data.songs + page.songs.filter { it.entry !in known }
    val after = page.continuation.takeIf { songs.size > data.songs.size && it != next }
    return data.copy(songs = songs, continuation = nextPage(data.playlist, songs.size, after))
}

/** Every song of the playlist, reading the pages not read yet. */
private suspend fun OnlineApi.allSongs(data: PlaylistData): List<SongItem> {
    var all = data
    var pages = 0
    while (all.continuation != null && pages++ < MAX_PAGES) all = nextOf(all)
    return all.songs
}

/** A playlist read to its end (the pages and the right-click menu share this). */
internal suspend fun OnlineApi.wholePlaylist(playlistId: String): PlaylistData {
    val data = firstPart(playlistId)
    return data.copy(songs = allSongs(data), continuation = null)
}

/** A playlist with its first songs. */
private suspend fun OnlineApi.firstPart(playlistId: String): PlaylistData {
    val page = playlist(playlistId)
    val next = nextPage(page.playlist, page.songs.size, page.songsContinuation ?: page.continuation)
    return PlaylistData(page.playlist, page.songs, next)
}

/** The songs in parts, for playing: what is read already, then each further page. */
private fun OnlineApi.parts(
    data: PlaylistData,
    filter: ContentFilter,
): Flow<List<Track>> =
    flow {
        var all = data
        emit(filter.apply(all.songs).map { it.toTrack() })
        var pages = 0
        while (all.continuation != null && pages++ < MAX_PAGES) {
            val before = all.songs.size
            all = nextOf(all)
            emit(filter.apply(all.songs.drop(before)).map { it.toTrack() })
        }
    }

@Composable
fun OnlinePlaylistScreen(playlistId: String) {
    val online = LocalOnline.current ?: return
    OnlinePage("playlist:$playlistId", { it.firstPart(playlistId) }) { data, loader ->
        PlaylistContent(online.api, data, loader)
    }
}

@Composable
private fun PlaylistContent(
    api: OnlineApi,
    data: PlaylistData,
    loader: PageLoader<PlaylistData>,
) {
    val actions = LocalPageActions.current
    val online = LocalOnline.current
    val filter = pageFilter() ?: return
    val tracks = remember(data, filter) { filter.apply(data.songs).map { it.toTrack() } }
    val extending by loader.extending.collectAsState()
    val state = rememberLazyListState()
    val atEnd by remember(state) {
        derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= state.layoutInfo.totalItemsCount - 8 }
    }
    LaunchedEffect(atEnd, data) { if (atEnd && data.continuation != null) loader.extend { api.nextOf(it) } }

    /** Plays the whole playlist from [index], reading its further pages as it goes. */
    fun playFrom(index: Int) {
        val filler = online?.filler
        if (filler == null) {
            actions.play?.invoke(tracks, index)
        } else {
            filler.play(api.parts(data, filter), index)
        }
    }

    LazyColumn(
        state = state,
        contentPadding = PaddingValues(bottom = 24.dp),
        modifier = Modifier.fillMaxSize().testTag("online-playlist"),
    ) {
        item(key = "header") { PlaylistHeader(api, data, tracks, filter, ::playFrom) }
        items(tracks.size, key = { "$it-${tracks[it].id}" }) { index ->
            val track = tracks[index]
            Box(Modifier.padding(horizontal = 8.dp)) {
                TrackRow(
                    track,
                    playing = track.id == actions.nowPlayingId,
                    onClick = if (actions.play == null) null else ({ playFrom(index) }),
                    testTag = "online-playlist-song",
                )
            }
        }
        if (extending) {
            item(key = "more") {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(28.dp))
                }
            }
        }
    }
}

@Composable
private fun PlaylistHeader(
    api: OnlineApi,
    data: PlaylistData,
    tracks: List<Track>,
    filter: ContentFilter,
    playFrom: (Int) -> Unit,
) {
    val actions = LocalPageActions.current
    val library = LocalLibrary.current
    val online = LocalOnline.current
    val scope = rememberCoroutineScope()
    val playlist = data.playlist
    val secondary = LocalYumaColors.current.textSecondary
    val copyFlow = remember(library, playlist.id) { library?.playlists?.savedCopy(playlist.id) ?: flowOf(null) }
    val copy by copyFlow.collectAsState(null)
    var busy by remember { mutableStateOf(false) }

    /** Reads the whole playlist, then gives it to [then]; the buttons wait meanwhile. */
    fun withAllSongs(then: suspend (List<SongItem>) -> Unit) {
        busy = true
        scope.launch {
            try {
                then(api.allSongs(data))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("pages", "Could not read the whole playlist: ${e.javaClass.simpleName}")
            } finally {
                busy = false
            }
        }
    }

    val canPlay = actions.play != null && tracks.isNotEmpty() && !busy
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Cover(playlist.thumbnail, 200.dp, shape = coverShape(radius = 12.dp), placeholder = Res.drawable.queue_music)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                playlist.title,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("playlist-title"),
            )
            val about = listOfNotNull(playlist.author?.name, playlist.songCountText).filter { it.isNotBlank() }
            if (about.isNotEmpty()) {
                Text(about.joinToString(" • "), style = MaterialTheme.typography.bodyMedium, color = secondary)
            }
            playlist.description?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            PageButtons(Modifier.padding(top = 8.dp)) {
                PageButton(
                    stringResource(Res.string.play_all),
                    Res.drawable.play,
                    "online-play",
                    onClick = { playFrom(0) },
                    primary = true,
                    enabled = canPlay,
                )
                PageButton(
                    stringResource(Res.string.shuffle),
                    Res.drawable.shuffle,
                    "online-shuffle",
                    // Shuffling needs the whole list first.
                    onClick = {
                        withAllSongs { all ->
                            actions.play?.invoke(filter.apply(all).map { it.toTrack() }.shuffled(), PlayerController.FROM_START)
                        }
                    },
                    enabled = canPlay,
                )
                val radio = playlist.radioEndpoint
                if (radio != null && online != null) {
                    PageButton(
                        stringResource(Res.string.radio),
                        Res.drawable.radio,
                        "online-radio",
                        onClick = {
                            online.filler?.play(flow { emit(api.queue(radio).map { it.toTrack() }) })
                        },
                        enabled = canPlay && online.filler != null,
                    )
                }
                DownloadAllButtons(tracks, enabled = !busy) { use ->
                    withAllSongs { all -> use(filter.apply(all).map { it.toTrack() }) }
                }
                val saved = copy
                if (library != null) {
                    if (playlist.isEditable) {
                        PageButton(
                            stringResource(Res.string.desktop_edit_playlist),
                            Res.drawable.edit,
                            "online-edit",
                            onClick = {
                                withAllSongs { all ->
                                    val id = library.playlists.saveOnline(playlist, all)
                                    actions.open(Screen.Playlist(id, playlist.title))
                                }
                            },
                            enabled = !busy,
                        )
                    } else {
                        PageButton(
                            stringResource(
                                if (saved != null) Res.string.desktop_saved_to_library else Res.string.desktop_save_to_library,
                            ),
                            if (saved != null) Res.drawable.check else Res.drawable.add,
                            "online-save",
                            onClick = {
                                if (saved != null) {
                                    library.playlists.removeSaved(saved.playlist)
                                } else {
                                    withAllSongs { all -> library.playlists.saveOnline(playlist, all) }
                                }
                            },
                            enabled = !busy,
                        )
                    }
                }
                CopyLinkButton(playlist.shareLink)
            }
            if (busy) {
                Text(
                    stringResource(Res.string.desktop_loading_all),
                    style = MaterialTheme.typography.bodySmall,
                    color = secondary,
                    modifier = Modifier.testTag("online-busy"),
                )
            }
        }
    }
}

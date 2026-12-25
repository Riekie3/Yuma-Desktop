/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// Stand-in: plain functions of the window's page files that the pages need, copied word for word
// (only "private" became "internal"). StandinPagesTest fails when the app's text changes.
package app.yumadesktop.ui.online

import app.yumadesktop.data.db.entities.Artist
import app.yumadesktop.library.ContentFilter
import app.yumadesktop.library.toTrack
import app.yumadesktop.online.OnlineApi
import app.yumadesktop.player.Track
import app.yumadesktop.player.toTrack
import app.yumadesktop.spotify.SpotifyMatcher
import app.yumadesktop.spotify.SpotifySong
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import re.muwmix.yuma.innertube.models.AlbumItem
import re.muwmix.yuma.innertube.models.PlaylistItem
import re.muwmix.yuma.innertube.models.SongItem
import re.muwmix.yuma.innertube.models.YTItem
import re.muwmix.yuma.innertube.pages.ArtistSection
import re.muwmix.yuma.innertube.pages.ChartsPage

// From ui/online/OnlinePlaylistScreen.kt

data class PlaylistData(
    val playlist: PlaylistItem,
    val songs: List<SongItem>,
    val continuation: String?,
)

internal const val MAX_PAGES = 200

internal fun PlaylistItem.songCount(): Int? =
    songCountText?.let { text -> Regex("\\d[\\d,.]*").find(text)?.value?.filter(Char::isDigit)?.toIntOrNull() }

internal fun nextPage(
    playlist: PlaylistItem,
    read: Int,
    continuation: String?,
): String? {
    val count = playlist.songCount()
    return continuation.takeIf { count == null || read < count }
}

internal val SongItem.entry: String get() = setVideoId ?: id

internal suspend fun OnlineApi.nextOf(data: PlaylistData): PlaylistData {
    val next = data.continuation ?: return data
    val page = playlistMore(next, data.playlist.id)
    val known = data.songs.mapTo(HashSet()) { it.entry }
    val songs = data.songs + page.songs.filter { it.entry !in known }
    val after = page.continuation.takeIf { songs.size > data.songs.size && it != next }
    return data.copy(songs = songs, continuation = nextPage(data.playlist, songs.size, after))
}

internal suspend fun OnlineApi.allSongs(data: PlaylistData): List<SongItem> {
    var all = data
    var pages = 0
    while (all.continuation != null && pages++ < MAX_PAGES) all = nextOf(all)
    return all.songs
}

internal suspend fun OnlineApi.wholePlaylist(playlistId: String): PlaylistData {
    val data = firstPart(playlistId)
    return data.copy(songs = allSongs(data), continuation = null)
}

internal suspend fun OnlineApi.firstPart(playlistId: String): PlaylistData {
    val page = playlist(playlistId)
    val next = nextPage(page.playlist, page.songs.size, page.songsContinuation ?: page.continuation)
    return PlaylistData(page.playlist, page.songs, next)
}

internal fun OnlineApi.parts(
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

// From ui/online/ExploreScreens.kt

fun newReleasesInOrder(
    albums: List<AlbumItem>,
    artists: List<Artist>,
): List<AlbumItem> {
    val played = artists.withIndex().associate { it.value.id to it.index }
    val followed =
        artists
            .filter { it.artist.bookmarkedAt != null }
            .withIndex()
            .associate { it.value.id to it.index }
    return albums
        .distinctBy { it.id }
        .sortedBy { album ->
            val ids = album.artists.orEmpty().mapNotNull { it.id }
            ids.firstNotNullOfOrNull { followed[it] }
                ?: ids.firstNotNullOfOrNull { played[it] }?.plus(followed.size)
                ?: Int.MAX_VALUE
        }
}

data class ItemRow(
    val title: String,
    val items: List<YTItem>,
    /** Songs shown as cards: used for videos, whose pictures matter. */
    val asCards: Boolean = false,
)

internal const val TOP_VIDEOS = "Top music videos"

fun chartRows(
    page: ChartsPage,
    filter: ContentFilter,
    fallbackTitle: String,
): List<ItemRow> =
    page.sections
        .mapNotNull { section ->
            val items = filter.apply(section.items).distinctBy { it.id }
            if (items.isEmpty()) return@mapNotNull null
            ItemRow(section.title.ifBlank { fallbackTitle }, items, asCards = section.title == TOP_VIDEOS)
        }.sortedBy { if (it.asCards) 1 else 0 }

// From ui/online/ArtistItemsScreen.kt

data class ItemList(
    val items: List<YTItem>,
    val continuation: String?,
)

// From ui/online/ArtistScreen.kt

internal const val SONGS_SHOWN = 5

internal fun topSongs(sections: List<ArtistSection>): List<Track> =
    sections
        .firstOrNull { section -> section.items.all { it is SongItem } }
        ?.items
        ?.filterIsInstance<SongItem>()
        ?.map { it.toTrack() }
        .orEmpty()

// From ui/online/SpotifyPlaylistScreen.kt

internal const val QUICK_MATCHES = 5
internal const val MATCH_SPACING_MS = 1_500L

fun SpotifyMatcher.parts(songs: List<SpotifySong>): Flow<List<Track>> =
    flow {
        var found = 0
        for (song in songs) {
            val track = match(song) ?: continue
            emit(listOf(track))
            if (++found >= QUICK_MATCHES) delay(MATCH_SPACING_MS)
        }
    }

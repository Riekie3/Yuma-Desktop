/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.online

import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.innertube.pages.AlbumPage
import moe.rukamori.archivetune.innertube.pages.ArtistItemsContinuationPage
import moe.rukamori.archivetune.innertube.pages.ArtistItemsPage
import moe.rukamori.archivetune.innertube.pages.ArtistPage
import moe.rukamori.archivetune.innertube.pages.BrowseResult
import moe.rukamori.archivetune.innertube.pages.ChartsPage
import moe.rukamori.archivetune.innertube.pages.HomePage
import moe.rukamori.archivetune.innertube.pages.MoodAndGenres
import moe.rukamori.archivetune.innertube.pages.PlaylistContinuationPage
import moe.rukamori.archivetune.innertube.pages.PlaylistPage
import moe.rukamori.archivetune.innertube.pages.RelatedPage
import moe.rukamori.archivetune.innertube.utils.completed

/**
 * What the pages ask YouTube Music for. Every call throws when it fails. The defaults refuse,
 * so that a test's stand-in only writes what it uses.
 */
interface OnlineApi {
    suspend fun home(
        params: String? = null,
        continuation: String? = null,
    ): HomePage = refuse("home")

    suspend fun artist(browseId: String): ArtistPage = refuse("artist")

    suspend fun album(browseId: String): AlbumPage = refuse("album")

    /** A playlist with its first songs. */
    suspend fun playlist(playlistId: String): PlaylistPage = refuse("playlist")

    suspend fun playlistMore(
        continuation: String,
        playlistId: String,
    ): PlaylistContinuationPage = refuse("playlist songs")

    /** The full list behind a row of an artist's page ("see all"). */
    suspend fun artistItems(endpoint: BrowseEndpoint): ArtistItemsPage = refuse("artist items")

    suspend fun artistItemsMore(continuation: String): ArtistItemsContinuationPage = refuse("artist items")

    /** The songs YouTube Music plays for [endpoint]: play, shuffle or radio of a page. */
    suspend fun queue(endpoint: WatchEndpoint): List<SongItem> = refuse("queue")

    /** The signed-in account's playlists (empty when signed out). */
    suspend fun accountPlaylists(): List<PlaylistItem> = emptyList()

    /** The newest albums, singles and EPs. */
    suspend fun newReleases(): List<AlbumItem> = refuse("new releases")

    /** Every mood and genre, in YouTube Music's groups. */
    suspend fun moods(): List<MoodAndGenres> = refuse("moods and genres")

    suspend fun charts(continuation: String? = null): ChartsPage = refuse("charts")

    /** Any other page of rows, such as a mood or a genre. */
    suspend fun browse(
        browseId: String,
        params: String?,
    ): BrowseResult = refuse("browse")

    /** Songs, albums, artists and playlists that go with a song; null when YouTube has none. */
    suspend fun related(songId: String): RelatedPage? = null

    private fun refuse(what: String): Nothing = throw UnsupportedOperationException("No $what here")
}

/** [OnlineApi] on the real YouTube Music, signed in as the account in use. */
open class YouTubeOnlineApi(
    private val session: YouTubeSession,
) : OnlineApi {
    /** Gets the session ready, then asks on a background thread. */
    protected suspend fun <T> onYouTube(block: suspend () -> Result<T>): T =
        withContext(Dispatchers.IO) {
            session.prepare()
            block().getOrThrow()
        }

    override suspend fun home(
        params: String?,
        continuation: String?,
    ): HomePage = onYouTube { YouTube.home(continuation = continuation, params = params) }

    override suspend fun artist(browseId: String): ArtistPage = onYouTube { YouTube.artist(browseId) }

    override suspend fun album(browseId: String): AlbumPage = onYouTube { YouTube.album(browseId) }

    override suspend fun playlist(playlistId: String): PlaylistPage = onYouTube { YouTube.playlist(playlistId) }

    override suspend fun playlistMore(
        continuation: String,
        playlistId: String,
    ): PlaylistContinuationPage = onYouTube { YouTube.playlistContinuation(continuation, playlistId) }

    override suspend fun artistItems(endpoint: BrowseEndpoint): ArtistItemsPage = onYouTube { YouTube.artistItems(endpoint) }

    override suspend fun artistItemsMore(continuation: String): ArtistItemsContinuationPage =
        onYouTube { YouTube.artistItemsContinuation(continuation) }

    override suspend fun queue(endpoint: WatchEndpoint): List<SongItem> = onYouTube { YouTube.next(endpoint) }.items

    override suspend fun accountPlaylists(): List<PlaylistItem> =
        withContext(Dispatchers.IO) {
            session.prepare()
            if (YouTube.cookie.isNullOrBlank()) return@withContext emptyList()
            YouTube
                .library("FEmusic_liked_playlists")
                .completed()
                .getOrThrow()
                .items
                .filterIsInstance<PlaylistItem>()
                // "SE" is the list of saved podcast episodes.
                .filterNot { it.id == "SE" }
        }

    override suspend fun newReleases(): List<AlbumItem> = onYouTube { YouTube.newReleaseAlbums() }

    override suspend fun moods(): List<MoodAndGenres> = onYouTube { YouTube.moodAndGenres() }

    override suspend fun charts(continuation: String?): ChartsPage = onYouTube { YouTube.getChartsPage(continuation) }

    override suspend fun browse(
        browseId: String,
        params: String?,
    ): BrowseResult = onYouTube { YouTube.browse(browseId, params) }

    override suspend fun related(songId: String): RelatedPage? =
        withContext(Dispatchers.IO) {
            session.prepare()
            val endpoint = YouTube.next(WatchEndpoint(videoId = songId)).getOrThrow().relatedEndpoint ?: return@withContext null
            YouTube.related(endpoint).getOrThrow()
        }
}

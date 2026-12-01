/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.spotify

import app.yumadesktop.platform.Log
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import moe.rukamori.archivetune.spotify.Spotify
import moe.rukamori.archivetune.spotify.SpotifyAuth
import moe.rukamori.archivetune.spotify.SpotifyGraphqlClient
import moe.rukamori.archivetune.spotify.SpotifyHashDiscovery
import moe.rukamori.archivetune.spotify.SpotifyHashRefresher
import moe.rukamori.archivetune.spotify.mapping.SpotifyEntityMapper
import java.io.File

/** An access token and when it stops working. [toString] hides it. */
class SpotifyToken(
    val accessToken: String,
    val expiresAtMs: Long,
) {
    override fun toString() = "SpotifyToken(<hidden>, expiresAtMs=$expiresAtMs)"
}

/** A playlist in the account's library. */
data class SpotifyPlaylistSummary(
    val id: String,
    val name: String,
    val owner: String?,
    /** Null when Spotify's list does not say. */
    val trackCount: Int?,
    val imageUrl: String?,
)

/** An error answer from Spotify, with its status (401: the token or cookie is not accepted). */
class SpotifyHttpException(
    val status: Int,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** What the session asks Spotify. [SpotifyCoreWeb] uses upstream's `spotifycore`; tests use their own. */
interface SpotifyWeb {
    suspend fun token(
        spDc: String,
        spKey: String,
    ): Result<SpotifyToken>

    suspend fun profile(accessToken: String): Result<SpotifyProfileDetails>

    /** Every playlist of the library, read to the end. */
    suspend fun playlists(accessToken: String): Result<List<SpotifyPlaylistSummary>>

    /** The songs of a playlist from [offset] on. */
    suspend fun playlistTracks(
        accessToken: String,
        playlistId: String,
        offset: Int,
    ): Result<SpotifyTrackPage> = Result.failure(UnsupportedOperationException("No Spotify songs here"))
}

/** Some songs of a playlist; [total] counts all its entries, [read] those this page covers. */
data class SpotifyTrackPage(
    val songs: List<SpotifySong>,
    val total: Int,
    val read: Int,
)

/** The account's name and picture. */
data class SpotifyProfileDetails(
    val name: String,
    val avatarUrl: String?,
)

object SpotifyCoreWeb : SpotifyWeb {
    // spotifycore keeps one token for all its calls; one call at a time sets and uses it.
    private val calls = Mutex()

    // 50 a page, as upstream asks; 40 pages are 2,000 playlists.
    private const val PAGE = 50
    private const val MAX_PAGES = 40
    private const val TRACK_PAGE = 100

    override suspend fun token(
        spDc: String,
        spKey: String,
    ): Result<SpotifyToken> =
        SpotifyAuth
            .fetchAccessToken(spDc, spKey)
            .map { SpotifyToken(it.accessToken, it.accessTokenExpirationTimestampMs) }
            .recoverCatching { throw it.asHttp() }

    override suspend fun profile(accessToken: String) =
        call(accessToken) {
            val user = Spotify.me().getOrThrow()
            SpotifyProfileDetails(user.displayName.orEmpty(), user.images.firstOrNull()?.url?.takeIf { it.isNotBlank() })
        }

    override suspend fun playlists(accessToken: String) =
        call(accessToken) {
            val all = mutableListOf<SpotifyPlaylistSummary>()
            var offset = 0
            for (page in 0 until MAX_PAGES) {
                val answer = Spotify.myPlaylists(limit = PAGE, offset = offset).getOrThrow()
                all +=
                    answer.items.map { playlist ->
                        SpotifyPlaylistSummary(
                            id = playlist.id,
                            name = playlist.name,
                            owner = playlist.owner?.displayName?.takeIf { it.isNotBlank() },
                            trackCount = playlist.tracks?.total,
                            imageUrl = playlist.images.firstOrNull()?.url?.takeIf { it.isNotBlank() },
                        )
                    }
                // The total counts every library entry; a page can hold fewer playlists than it
                // asked for (other entries are left out), so the next page starts a full page on.
                offset += PAGE
                if (offset >= answer.total) return@call all.distinctBy { it.id }
            }
            throw IllegalStateException("The Spotify library has too many pages")
        }

    override suspend fun playlistTracks(
        accessToken: String,
        playlistId: String,
        offset: Int,
    ) = call(accessToken) {
        val answer = Spotify.playlistTracks(playlistId, limit = TRACK_PAGE, offset = offset).getOrThrow()
        val songs =
            answer.items.mapNotNull { item ->
                val track = item.track ?: return@mapNotNull null
                // Files on the listener's own devices have no match to look for.
                if (item.isLocal || track.isLocal || track.id.isBlank() || track.name.isBlank()) return@mapNotNull null
                SpotifySong(
                    id = track.id,
                    title = track.name,
                    artists = track.artists.map { it.name }.filter { it.isNotBlank() },
                    album = track.album?.name?.takeIf { it.isNotBlank() },
                    durationMs = track.durationMs,
                    explicit = track.explicit,
                    imageUrl = SpotifyEntityMapper.getTrackThumbnail(track),
                    isrc = track.externalIds?.isrc,
                )
            }
        SpotifyTrackPage(songs, answer.total, answer.items.size)
    }

    private suspend fun <T> call(
        accessToken: String,
        block: suspend () -> T,
    ): Result<T> =
        calls.withLock {
            try {
                Spotify.accessToken = accessToken
                Result.success(block())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error.asHttp())
            }
        }

    private fun Throwable.asHttp(): Throwable =
        if (this is Spotify.SpotifyException) SpotifyHttpException(statusCode, message, this) else this

    /**
     * What upstream's app sets up at start (App.kt): spotifycore's log, and the refresher that
     * finds the web player's current query ids when Spotify changes them, remembered in [cache].
     */
    fun install(cache: File) {
        Spotify.logger = { level, message ->
            // Warnings and errors only, one line, short: answers are not logged.
            val line = message.lineSequence().firstOrNull().orEmpty().take(200)
            when (level) {
                "E" -> Log.w(TAG, line)
                "W" -> Log.w(TAG, line)
                else -> Unit
            }
        }
        Spotify.hashRefresher =
            SpotifyHashRefresher(
                discovery =
                    SpotifyHashDiscovery(
                        fetch = { url -> SpotifyGraphqlClient.gqlClient.get(url) { header(HttpHeaders.Accept, "*/*") }.bodyAsText() },
                    ),
                store = File(cache, "spotify-gql-hashes.json"),
            )
    }

    private const val TAG = "spotify"
}

/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/playlistcopy/PlaylistCopyMatcher.kt
 * @ 525b6cf. Changed for the desktop: two searches at a time instead of four (a long playlist
 * is many searches in a row, and YouTube has asked this app to prove it is not a bot before),
 * and any failed search, not only a network error, is reported as "the search failed".
 */
package app.yumadesktop.playlistcopy

import app.yumadesktop.player.Track
import app.yumadesktop.spotify.SpotifySong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/** How many songs are searched for at once. */
const val CopySearchesAtOnce = 2

sealed interface TrackMatch {
    data class Found(
        val track: Track,
    ) : TrackMatch

    data object NotFound : TrackMatch

    data object SearchFailed : TrackMatch
}

/** The YouTube Music song for each of [songs], in the same order. */
suspend fun resolveSpotifySongs(
    songs: List<SpotifySong>,
    resolve: suspend (SpotifySong) -> Track?,
    concurrency: Int = CopySearchesAtOnce,
    onProgress: (completed: Int) -> Unit = {},
): List<TrackMatch> =
    withContext(Dispatchers.IO) {
        val permits = Semaphore(concurrency.coerceAtLeast(1))
        val completed = AtomicInteger()
        coroutineScope {
            songs
                .map { song ->
                    async {
                        val match =
                            permits.withPermit {
                                try {
                                    resolve(song)?.let { TrackMatch.Found(it) } ?: TrackMatch.NotFound
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Exception) {
                                    TrackMatch.SearchFailed
                                }
                            }
                        // Counted and reported together, so the counts reach the screen in order.
                        synchronized(completed) { onProgress(completed.incrementAndGet()) }
                        match
                    }
                }.awaitAll()
        }
    }

/** What matching a playlist gave: the songs found, in the playlist's order, and the ones that were not. */
data class CopyMatchResult(
    val matched: List<Track>,
    val failed: List<CopyFailure>,
)

suspend fun matchSpotifySongs(
    songs: List<SpotifySong>,
    resolve: suspend (SpotifySong) -> Track?,
    concurrency: Int = CopySearchesAtOnce,
    onProgress: (completed: Int) -> Unit = {},
): CopyMatchResult {
    val matches = resolveSpotifySongs(songs, resolve, concurrency, onProgress)
    val matched = ArrayList<Track>(songs.size)
    val failed = ArrayList<CopyFailure>()
    songs.zip(matches).forEach { (song, match) ->
        when (match) {
            is TrackMatch.Found -> matched += match.track
            TrackMatch.NotFound -> failed += song.toCopyFailure(CopyFailureReason.NO_MATCH)
            TrackMatch.SearchFailed -> failed += song.toCopyFailure(CopyFailureReason.SEARCH_FAILED)
        }
    }
    return CopyMatchResult(matched, failed)
}

private fun SpotifySong.toCopyFailure(reason: CopyFailureReason) =
    CopyFailure(title = title, artist = artists.joinToString(), reason = reason)

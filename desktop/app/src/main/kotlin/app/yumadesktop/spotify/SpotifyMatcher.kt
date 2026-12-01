/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/spotify/SpotifyPlaybackResolver.kt
 * @ 525b6cf, without the explicit re-check, the priorities and the summary search.
 */
package app.yumadesktop.spotify

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.data.db.entities.SpotifyMatchEntity
import app.yumadesktop.library.toTrack
import app.yumadesktop.platform.Log
import app.yumadesktop.player.Track
import app.yumadesktop.player.toTrack
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.spotify.mapping.SpotifyQueryBuilder
import moe.rukamori.archivetune.spotify.matching.SpotifySearchScorer
import moe.rukamori.archivetune.spotify.matching.TrackMatcher
import moe.rukamori.archivetune.spotify.matching.TrackQuery
import moe.rukamori.archivetune.spotify.models.SpotifySimpleArtist
import moe.rukamori.archivetune.spotify.models.SpotifyTrack

/** A song of a Spotify playlist. */
data class SpotifySong(
    val id: String,
    val title: String,
    val artists: List<String>,
    val album: String? = null,
    val durationMs: Int = 0,
    val explicit: Boolean = false,
    val imageUrl: String? = null,
    val isrc: String? = null,
)

/**
 * Finds the YouTube Music song for a Spotify one. A match is remembered in the library's
 * database, so each song is searched for once.
 */
class SpotifyMatcher(
    private val database: MusicDatabase,
    /** Songs YouTube Music finds for a query. */
    private val search: suspend (String) -> List<SongItem>,
) {
    private val matcher = TrackMatcher()
    private val scorer = SpotifySearchScorer(matcher)

    /** The song to play for [song], or null when nothing looks like it. Throws when offline. */
    suspend fun match(song: SpotifySong): Track? {
        stored(song)?.let { return it }
        val query =
            TrackQuery(
                artist = song.artists.joinToString(", "),
                title = song.title,
                album = song.album,
                isrc = song.isrc,
                durationMs = song.durationMs.toLong(),
                explicit = song.explicit,
            )
        val asked =
            listOf(
                SpotifyQueryBuilder.buildSearchQuery(
                    SpotifyTrack(
                        id = song.id,
                        name = song.title,
                        artists = song.artists.map { SpotifySimpleArtist(name = it) },
                        durationMs = song.durationMs,
                    ),
                ),
                "${song.artists.joinToString(" ")} ${song.title}".trim(),
                song.title.trim(),
            ).filter { it.isNotBlank() }.distinct()

        for (text in asked) {
            val candidates = search(text).distinctBy { it.id }
            val decision = decide(query, candidates) ?: continue
            val best = decision.accepted ?: continue
            database.insert(
                SpotifyMatchEntity(
                    spotifyId = song.id,
                    youtubeId = best.id,
                    title = song.title,
                    artist = song.artists.joinToString(" "),
                    matchScore = decision.score,
                    isrc = song.isrc,
                ),
            )
            val found = best.toTrack()
            return found.copy(
                thumbnailUrl = song.imageUrl ?: found.thumbnailUrl,
                durationSeconds = (song.durationMs / 1000).takeIf { it > 0 } ?: found.durationSeconds,
                explicit = song.explicit || found.explicit,
            )
        }
        Log.i("spotify", "No YouTube Music song looks like a Spotify one")
        return null
    }

    /** A match found before, if the library still has that song or it can be played by its id. */
    private suspend fun stored(song: SpotifySong): Track? {
        val match = database.getSpotifyMatch(song.id) ?: return null
        database.getSongById(match.youtubeId)?.let { return it.toTrack() }
        return Track(
            id = match.youtubeId,
            title = song.title,
            artists = song.artists.joinToString(),
            thumbnailUrl = song.imageUrl,
            durationSeconds = (song.durationMs / 1000).takeIf { it > 0 },
            explicit = song.explicit,
        )
    }

    private fun decide(
        query: TrackQuery,
        candidates: List<SongItem>,
    ): SpotifySearchScorer.CandidateDecision<SongItem>? {
        if (candidates.isEmpty()) return null
        val strict =
            scorer.pickGeneric(
                track = query,
                candidates = candidates.filter { (it.duration ?: 0) > 0 },
                titleOf = { it.title },
                artistsOf = { item -> item.artists.map { it.name } },
                durationMsOf = { (it.duration ?: 0) * 1000L },
                explicitOf = { it.explicit },
            )
        if (strict.accepted != null) return strict
        return scorer.pickByTokenOverlap(
            track = query,
            candidates = candidates,
            titleOf = { it.title },
            artistsOf = { item -> item.artists.map { it.name } },
            durationMsOf = { (it.duration ?: 0) * 1000L },
            explicitOf = { it.explicit },
        ) ?: strict
    }
}

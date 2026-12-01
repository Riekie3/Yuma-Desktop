/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */
// Ported from app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/stats/StatsViewModel.kt
// and ui/screens/yearinmusic/YearInMusicViewModel.kt @ 525b6cf
package app.yumadesktop.stats

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.data.db.entities.Album
import app.yumadesktop.data.db.entities.Artist
import app.yumadesktop.data.db.entities.Song
import app.yumadesktop.data.db.entities.SongWithStats
import app.yumadesktop.online.OnlineApi
import app.yumadesktop.platform.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.LocalDateTime

/** One song of a list of the most played: the saved song and what was heard of it. */
data class PlayedSong(
    val song: Song,
    val plays: Int,
    val time: Long,
)

/** Everything the statistics show of one span of time. */
data class Stats(
    val plays: Int,
    val time: Long,
    /** Most listened first. */
    val songs: List<PlayedSong>,
    val artists: List<Artist>,
    val albums: List<Album>,
    /** Time listened in each hour of the day, 0 to 23. */
    val byHour: List<Long>,
    /** Time listened on each day of the week, Sunday first. */
    val byDay: List<Long>,
) {
    val empty: Boolean get() = plays == 0
}

/** How many artists' pictures are read at once. */
private const val PICTURES = 6

/** The statistics of the local listening history. Blocked artists are left out. */
class StatsController(
    private val database: MusicDatabase,
) {
    /** The earliest play kept, or null while there is none. */
    val firstPlay: Flow<LocalDateTime?> = database.earliestPlay()

    fun stats(span: TimeSpan): Flow<Stats> {
        val songs =
            combine(
                database.mostPlayedSongs(fromTimeStamp = span.from, limit = -1, toTimeStamp = span.to),
                database.mostPlayedSongsStats(fromTimeStamp = span.from, limit = -1, toTimeStamp = span.to),
            ) { songs, heard -> played(songs, heard) }
        val charts =
            combine(
                database.listeningByHour(span.from, span.to),
                database.listeningByDayOfWeek(span.from, span.to),
            ) { hours, days ->
                val hour = hours.associate { it.slot to it.timeListened }
                val day = days.associate { it.slot to it.timeListened }
                List(24) { hour[it] ?: 0L } to List(7) { day[it] ?: 0L }
            }
        val others =
            combine(
                database.mostPlayedArtists(fromTimeStamp = span.from, limit = -1, toTimeStamp = span.to),
                database.mostPlayedAlbums(fromTimeStamp = span.from, limit = -1, toTimeStamp = span.to),
            ) { artists, albums ->
                // The queries also give those heard only outside the span.
                val heardArtists = artists.filter { it.artist.blockedAt == null && it.songCount > 0 }
                val heardAlbums =
                    albums.filter { album -> (album.songCountListened ?: 0) > 0 && album.artists.none { it.blockedAt != null } }
                heardArtists.sortedByDescending { it.timeListened ?: 0 } to heardAlbums
            }
        return combine(database.listeningTotals(span.from, span.to), songs, others, charts) { totals, played, other, chart ->
            Stats(
                plays = totals.totalPlayCount,
                time = totals.totalTimeListened,
                songs = played,
                artists = other.first,
                albums = other.second,
                byHour = chart.first,
                byDay = chart.second,
            )
        }
    }

    /**
     * The history knows an artist's name only. As Android does, the pictures of the [artists]
     * shown are read from their pages and saved; one that cannot be read stays without.
     */
    suspend fun fillPictures(
        artists: List<Artist>,
        api: OnlineApi,
    ) {
        for (artist in artists.map { it.artist }.filter { it.isYouTubeArtist && it.thumbnailUrl == null }.take(PICTURES)) {
            try {
                val page = api.artist(artist.id)
                database.update(artist, page)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("stats", "No picture for an artist: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun played(
        songs: List<Song>,
        heard: List<SongWithStats>,
    ): List<PlayedSong> {
        val counts = heard.associateBy { it.id }
        return songs
            .filter { song -> song.artists.none { it.blockedAt != null } }
            .mapNotNull { song ->
                val count = counts[song.id]?.takeIf { it.songCountListened > 0 } ?: return@mapNotNull null
                PlayedSong(song, count.songCountListened, count.timeListened ?: 0)
            }.sortedByDescending { it.time }
    }
}

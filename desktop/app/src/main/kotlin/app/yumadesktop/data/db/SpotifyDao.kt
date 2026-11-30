/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from database/src/main/kotlin/moe/rukamori/archivetune/db/SpotifyDao.kt @ 525b6cf
 */

package app.yumadesktop.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import app.yumadesktop.data.db.entities.Playlist
import app.yumadesktop.data.db.entities.SpotifyMatchEntity

// YUMA-DESKTOP: Room on the desktop only allows suspend DAO functions, so the blocking
// ones of upstream are suspend here (functions returning Flow are unchanged). Logged in
// DECISIONS.md (3.1).

@Dao
interface SpotifyDao {
    @Query("SELECT * FROM spotify_match WHERE spotifyId = :spotifyId")
    fun spotifyMatch(spotifyId: String): Flow<SpotifyMatchEntity?>

    @Query("SELECT * FROM spotify_match WHERE spotifyId = :spotifyId")
    suspend fun getSpotifyMatch(spotifyId: String): SpotifyMatchEntity?

    @Query("SELECT * FROM spotify_match WHERE youtubeId = :youtubeId")
    fun spotifyMatchByYouTubeId(youtubeId: String): Flow<SpotifyMatchEntity?>

    @Query("SELECT * FROM spotify_match WHERE youtubeId = :youtubeId")
    suspend fun getSpotifyMatchByYouTubeId(youtubeId: String): SpotifyMatchEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(spotifyMatch: SpotifyMatchEntity)

    @Query("DELETE FROM spotify_match WHERE spotifyId NOT GLOB '*[^0-9]*'")
    suspend fun deleteLegacyLocalFileMatches(): Int

    @Transaction
    @Query("SELECT *, (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = playlist.id) AS songCount FROM playlist WHERE spotifyId = :spotifyId")
    fun playlistBySpotifyId(spotifyId: String): Flow<Playlist?>

    @Query("SELECT * FROM spotify_match WHERE spotifyId IN (:spotifyIds)")
    suspend fun rawGetSpotifyMatches(spotifyIds: List<String>): List<SpotifyMatchEntity>

    suspend fun getSpotifyMatches(spotifyIds: List<String>): List<SpotifyMatchEntity> {
        return spotifyIds.chunked(500).flatMap { chunk ->
            rawGetSpotifyMatches(chunk)
        }
    }

    @Query("SELECT * FROM spotify_match WHERE youtubeId IN (:youtubeIds)")
    suspend fun rawGetSpotifyMatchesByYouTubeIds(youtubeIds: List<String>): List<SpotifyMatchEntity>

    suspend fun getSpotifyMatchesByYouTubeIds(youtubeIds: List<String>): List<SpotifyMatchEntity> {
        return youtubeIds.chunked(500).flatMap { chunk ->
            rawGetSpotifyMatchesByYouTubeIds(chunk)
        }
    }
}

/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from database/src/main/kotlin/moe/rukamori/archivetune/db/HistoryDao.kt @ 525b6cf
 */

package app.yumadesktop.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import app.yumadesktop.data.db.entities.Event
import app.yumadesktop.data.db.entities.EventWithSong
import app.yumadesktop.data.db.entities.LibraryTopMixEntity
import app.yumadesktop.data.db.entities.LibraryTopMixSongMap
import app.yumadesktop.data.db.entities.ListeningBySlot
import app.yumadesktop.data.db.entities.ListeningTotals
import app.yumadesktop.data.db.entities.PlayCountEntity
import app.yumadesktop.data.db.entities.SearchHistory
import app.yumadesktop.data.db.entities.Song
import java.time.LocalDateTime
import java.time.ZoneOffset

// YUMA-DESKTOP: Room on the desktop only allows suspend DAO functions, so the blocking
// ones of upstream are suspend here (functions returning Flow are unchanged). Logged in
// DECISIONS.md (3.1).

@Dao
interface HistoryDao {
    @Transaction
    @Query("SELECT * FROM event ORDER BY rowId DESC")
    fun events(): Flow<List<EventWithSong>>

    // YUMA-DESKTOP: the history screen shows only the newest plays, so the list stays light.
    @Transaction
    @Query("SELECT * FROM event ORDER BY rowId DESC LIMIT :limit")
    fun recentEvents(limit: Int): Flow<List<EventWithSong>>

    @Transaction
    @Query(
        """
        SELECT song.*
        FROM song
        JOIN (
            SELECT songId, MAX(rowId) AS latestRowId
            FROM event
            GROUP BY songId
            ORDER BY latestRowId DESC
            LIMIT :limit
        ) recent ON song.id = recent.songId
        ORDER BY recent.latestRowId DESC
        """,
    )
    fun recentSongs(limit: Int = 100): Flow<List<Song>>

    @Query("SELECT * FROM library_top_mix ORDER BY position LIMIT :limit")
    fun libraryTopMixes(limit: Int): Flow<List<LibraryTopMixEntity>>

    @Transaction
    @Query(
        """
        SELECT song.*
        FROM song
        INNER JOIN library_top_mix_song_map ON library_top_mix_song_map.songId = song.id
        WHERE library_top_mix_song_map.mixId = :mixId
        ORDER BY library_top_mix_song_map.position
        """,
    )
    suspend fun libraryTopMixSongs(mixId: String): List<Song>

    @Query(
        """
        SELECT CAST(strftime('%H', datetime(timestamp / 1000, 'unixepoch')) AS INTEGER) AS slot,
               SUM(playTime) AS timeListened
        FROM event
        WHERE timestamp > :fromTimestamp AND timestamp <= :toTimestamp
        GROUP BY slot
        ORDER BY slot
        """,
    )
    // YUMA-DESKTOP: upstream adds 'localtime', which shifts each play by the time zone twice.
    fun listeningByHour(
        fromTimestamp: Long,
        toTimestamp: Long,
    ): Flow<List<ListeningBySlot>>

    @Query(
        """
        SELECT CAST(strftime('%w', datetime(timestamp / 1000, 'unixepoch')) AS INTEGER) AS slot,
               SUM(playTime) AS timeListened
        FROM event
        WHERE timestamp > :fromTimestamp AND timestamp <= :toTimestamp
        GROUP BY slot
        ORDER BY slot
        """,
    )
    fun listeningByDayOfWeek(
        fromTimestamp: Long,
        toTimestamp: Long,
    ): Flow<List<ListeningBySlot>>

    @Query(
        """
        SELECT COUNT(1) AS totalPlayCount,
               COALESCE(SUM(playTime), 0) AS totalTimeListened
        FROM event
        WHERE timestamp > :fromTimestamp AND timestamp <= :toTimestamp
        """,
    )
    fun listeningTotals(
        fromTimestamp: Long,
        toTimestamp: Long,
    ): Flow<ListeningTotals>

    @Transaction
    @Query("SELECT * FROM event ORDER BY rowId ASC LIMIT 1")
    fun firstEvent(): Flow<EventWithSong?>

    // YUMA-DESKTOP: the earliest by its time; [firstEvent] is only the first one written.
    @Query("SELECT timestamp FROM event ORDER BY timestamp ASC LIMIT 1")
    fun earliestPlay(): Flow<LocalDateTime?>

    @Query("SELECT songId FROM event ORDER BY rowId DESC LIMIT 1")
    fun lastEventSongId(): Flow<String?>

    @Transaction
    @Query("DELETE FROM event")
    suspend fun clearListenHistory()

    @Transaction
    @Query("DELETE FROM event WHERE id IN (:eventIds)")
    suspend fun deleteEventsByIds(eventIds: List<Long>)

    @Transaction
    @Query("SELECT * FROM search_history WHERE `query` LIKE :query || '%' ORDER BY id DESC")
    fun searchHistory(query: String = ""): Flow<List<SearchHistory>>

    @Transaction
    @Query("DELETE FROM search_history")
    suspend fun clearSearchHistory()

    @Query("UPDATE song SET totalPlayTime = totalPlayTime + :playTime WHERE id = :songId")
    suspend fun incrementTotalPlayTime(
        songId: String,
        playTime: Long,
    )

    @Query("SELECT sum(count) from playCount WHERE song = :songId")
    fun getLifetimePlayCount(songId: String?): Flow<Int>

    @Query("SELECT sum(count) from playCount WHERE song = :songId AND year = :year")
    fun getPlayCountByYear(
        songId: String?,
        year: Int,
    ): Flow<Int>

    @Query("SELECT count from playCount WHERE song = :songId AND year = :year AND month = :month")
    fun getPlayCountByMonth(
        songId: String?,
        year: Int,
        month: Int,
    ): Flow<Int>

    @Query("UPDATE playCount SET count = count + 1 WHERE song = :songId AND year = :year AND month = :month")
    suspend fun incrementPlayCount(
        songId: String,
        year: Int,
        month: Int,
    )

    /**
     * Increment by one the play count with today's year and month.
     */
    suspend fun incrementPlayCount(songId: String) {
        val time = LocalDateTime.now().atOffset(ZoneOffset.UTC)
        val oldCount = getPlayCountByMonth(songId, time.year, time.monthValue).first()

        // add new
        if (oldCount <= 0) {
            insert(PlayCountEntity(songId, time.year, time.monthValue, 0))
        }
        incrementPlayCount(songId, time.year, time.monthValue)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(searchHistory: SearchHistory)

    @Delete
    suspend fun delete(searchHistory: SearchHistory)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(event: Event): Long

    @Delete
    suspend fun delete(event: Event)

    @Query("UPDATE event SET playTime = :playTime WHERE id = :eventId")
    suspend fun updateEventPlayTime(
        eventId: Long,
        playTime: Long,
    )

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(playCountEntity: PlayCountEntity): Long

    @Query("DELETE FROM playCount WHERE song NOT IN (SELECT id FROM song)")
    suspend fun prunePlayCounts()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInternal(libraryTopMix: LibraryTopMixEntity)

    suspend fun insert(libraryTopMix: LibraryTopMixEntity) {
        insertInternal(libraryTopMix)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInternal(libraryTopMixSongMap: LibraryTopMixSongMap)

    suspend fun insert(libraryTopMixSongMap: LibraryTopMixSongMap) {
        insertInternal(libraryTopMixSongMap)
    }

    @Query("DELETE FROM library_top_mix")
    suspend fun deleteLibraryTopMixesInternal()

    suspend fun deleteLibraryTopMixes() {
        deleteLibraryTopMixesInternal()
    }
}

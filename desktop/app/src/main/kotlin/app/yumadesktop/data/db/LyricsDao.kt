/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from database/src/main/kotlin/moe/rukamori/archivetune/db/LyricsDao.kt @ 525b6cf
 */

package app.yumadesktop.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import app.yumadesktop.data.db.entities.FormatEntity
import app.yumadesktop.data.db.entities.LyricsEntity

// YUMA-DESKTOP: Room on the desktop only allows suspend DAO functions, so the blocking
// ones of upstream are suspend here (functions returning Flow are unchanged). Logged in
// DECISIONS.md (3.1).

@Dao
interface LyricsDao {
    @Transaction
    @Query("SELECT * FROM format WHERE id = :id")
    fun format(id: String?): Flow<FormatEntity?>

    @Query("SELECT * FROM format WHERE id = :id LIMIT 1")
    suspend fun getFormatById(id: String): FormatEntity?

    @Transaction
    @Query("SELECT * FROM lyrics WHERE id = :id")
    fun lyrics(id: String?): Flow<LyricsEntity?>

    @Transaction
    @Query("SELECT * FROM lyrics WHERE id = :id LIMIT 1")
    suspend fun getLyricsById(id: String): LyricsEntity?

    @Transaction
    @Query("SELECT * FROM lyrics WHERE id IN (:ids)")
    suspend fun getLyricsByIds(ids: List<String>): List<LyricsEntity>

    @Query("DELETE FROM lyrics")
    suspend fun clearAllLyrics()

    @Upsert
    suspend fun upsert(lyrics: LyricsEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(lyrics: LyricsEntity): Long

    @Transaction
    suspend fun insertLyricsIfAbsent(
        id: String,
        lyrics: String,
        source: String = LyricsEntity.Source.REMOTE.value,
        updatedAt: Long = System.currentTimeMillis(),
    ) {
        insert(
            LyricsEntity(
                id = id,
                lyrics = lyrics,
                source = source,
                updatedAt = updatedAt,
            ),
        )
    }

    @Transaction
    suspend fun replaceLyrics(
        id: String,
        lyrics: String,
        source: String,
        updatedAt: Long = System.currentTimeMillis(),
    ) {
        upsert(
            LyricsEntity(
                id = id,
                lyrics = lyrics,
                source = source,
                updatedAt = updatedAt,
            ),
        )
    }

    @Upsert
    suspend fun upsert(format: FormatEntity)

    @Query("DELETE FROM format WHERE id NOT IN (SELECT id FROM song) AND CASE WHEN SUBSTR(id, -5) = '_FLAC' THEN SUBSTR(id, 1, LENGTH(id) - 5) WHEN SUBSTR(id, -9) = '_YT_MUSIC' THEN SUBSTR(id, 1, LENGTH(id) - 9) ELSE id END NOT IN (SELECT id FROM song)")
    suspend fun pruneFormats()

    @Delete
    suspend fun delete(lyrics: LyricsEntity)
}

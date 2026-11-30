/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from database/src/main/kotlin/moe/rukamori/archivetune/db/TrackAnalysisDao.kt @ 525b6cf
 */

package app.yumadesktop.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.yumadesktop.data.db.entities.TrackAnalysisEntity

// YUMA-DESKTOP: Room on the desktop only allows suspend DAO functions, so the blocking
// ones of upstream are suspend here (functions returning Flow are unchanged). Logged in
// DECISIONS.md (3.1).

@Dao
interface TrackAnalysisDao {
    @Query("SELECT * FROM track_analysis WHERE trackId = :trackId")
    suspend fun get(trackId: String): TrackAnalysisEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: TrackAnalysisEntity)
}

/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from database/src/main/kotlin/moe/rukamori/archivetune/db/entities/PlaylistPlayCount.kt @ 525b6cf
 */

package app.yumadesktop.data.db.entities

data class PlaylistPlayCount(
    val playlistId: String,
    val playCount: Long,
)

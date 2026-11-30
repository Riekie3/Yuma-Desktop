/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.data.db.entities

import androidx.compose.runtime.Immutable

/** An album as the library's songs know it (task 3.5; the full album pages come in 5.4). */
@Immutable
data class LibraryAlbum(
    val id: String,
    val title: String,
    val thumbnailUrl: String?,
    /** How many of its songs are in the library. */
    val songCount: Int,
    /** When the first of them was added (milliseconds, as the database stores times). */
    val addedAt: Long,
    val playTime: Long,
)

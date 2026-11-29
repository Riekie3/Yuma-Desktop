/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import moe.rukamori.archivetune.innertube.models.SongItem

/** A song the player can queue: what the screens need to show it, plus the YouTube id to stream it. */
data class Track(
    val id: String,
    val title: String,
    val artists: String,
    val thumbnailUrl: String? = null,
    val durationSeconds: Int? = null,
    val explicit: Boolean = false,
)

fun SongItem.toTrack(): Track =
    Track(
        id = id,
        title = title,
        artists = artists.joinToString { it.name },
        thumbnailUrl = thumbnail,
        durationSeconds = duration,
        explicit = explicit,
    )

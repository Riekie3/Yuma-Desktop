/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import kotlinx.serialization.Serializable
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_OMV
import moe.rukamori.archivetune.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_UGC

/** One of a song's artists. [id] is the YouTube channel id, when YouTube gives one. */
@Serializable
data class TrackArtist(
    val id: String?,
    val name: String,
)

/**
 * A song the player can queue: what the screens need to show it, plus the YouTube id to stream it.
 * The rest is kept so the song can be saved to the database (likes, history, playlists).
 * Serializable because the queue is saved between runs.
 */
@Serializable
data class Track(
    val id: String,
    val title: String,
    val artists: String,
    val thumbnailUrl: String? = null,
    val durationSeconds: Int? = null,
    val explicit: Boolean = false,
    /** The artists one by one; empty when only the combined [artists] text is known. */
    val artistList: List<TrackArtist> = emptyList(),
    val albumId: String? = null,
    val albumName: String? = null,
    /** A music video rather than an album track (for "Hide music videos"). */
    val isVideo: Boolean = false,
)

fun SongItem.toTrack(): Track =
    Track(
        id = id,
        title = title,
        artists = artists.joinToString { it.name },
        thumbnailUrl = thumbnail,
        durationSeconds = duration,
        explicit = explicit,
        artistList = artists.map { TrackArtist(it.id, it.name) },
        albumId = album?.id,
        albumName = album?.name,
        isVideo =
            endpoint?.watchEndpointMusicSupportedConfigs?.watchEndpointMusicConfig?.musicVideoType in
                listOf(MUSIC_VIDEO_TYPE_OMV, MUSIC_VIDEO_TYPE_UGC),
    )

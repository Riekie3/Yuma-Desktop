/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.library

import app.yumadesktop.data.db.entities.Song
import app.yumadesktop.data.models.MediaMetadata
import app.yumadesktop.data.utils.resize
import app.yumadesktop.player.Track
import app.yumadesktop.player.TrackArtist

/** The cover size saved with a song, as on Android (`toMediaMetadata`). */
private const val SavedCoverPx = 1080

/** What is saved in the database for a song from the player or a list. */
fun Track.toMediaMetadata(): MediaMetadata =
    MediaMetadata(
        id = id,
        title = title,
        artists =
            artistList.map { MediaMetadata.Artist(id = it.id, name = it.name) }.ifEmpty {
                listOf(MediaMetadata.Artist(id = null, name = artists)).filter { artists.isNotBlank() }
            },
        duration = durationSeconds ?: -1,
        thumbnailUrl = thumbnailUrl?.resize(SavedCoverPx, SavedCoverPx),
        album = albumId?.let { MediaMetadata.Album(id = it, title = albumName.orEmpty()) },
        explicit = explicit,
        isMusicVideo = isVideo,
    )

/** A saved song, ready to show or play. */
fun Song.toTrack(): Track {
    val ordered = artists.map { TrackArtist(it.id, it.name) }
    return Track(
        id = song.id,
        title = song.title,
        artists = ordered.joinToString { it.name },
        thumbnailUrl = song.thumbnailUrl,
        durationSeconds = song.duration.takeIf { it > 0 },
        explicit = song.explicit,
        artistList = ordered,
        albumId = song.albumId,
        albumName = song.albumName,
    )
}

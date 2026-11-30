/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */
// Ported from app/src/main/kotlin/moe/rukamori/archivetune/extensions/BlockedContentExt.kt
// and app/src/main/kotlin/moe/rukamori/archivetune/playback/queues/Queue.kt @ 525b6cf
package app.yumadesktop.library

import app.yumadesktop.data.db.entities.Song
import app.yumadesktop.player.Track
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.models.filterExplicit
import moe.rukamori.archivetune.innertube.models.filterVideo

/** How a name is compared with a blocked artist's name. */
fun artistNameKey(name: String): String = name.trim().lowercase()

/** What the user does not want to see: blocked artists, and optionally explicit songs and videos. */
data class ContentFilter(
    val hideExplicit: Boolean = false,
    val hideVideo: Boolean = false,
    val blockedArtistIds: Set<String> = emptySet(),
    /** As [artistNameKey] makes them. */
    val blockedArtistNames: Set<String> = emptySet(),
) {
    private fun blocks(
        id: String?,
        name: String,
    ): Boolean = (id != null && id in blockedArtistIds) || artistNameKey(name) in blockedArtistNames

    /** Search results (and later home and radio) without what is not wanted. */
    fun <T : YTItem> apply(items: List<T>): List<T> =
        items.filterExplicit(hideExplicit).filterVideo(hideVideo).filter { item ->
            when (item) {
                is ArtistItem -> item.id !in blockedArtistIds
                is SongItem -> item.artists.none { blocks(it.id, it.name) }
                is AlbumItem -> item.artists.orEmpty().none { blocks(it.id, it.name) }
                is PlaylistItem -> item.author?.let { it.id !in blockedArtistIds } ?: true
                else -> true
            }
        }

    /** Whether one of the song's artists is blocked. */
    fun blocksArtistOf(track: Track): Boolean =
        if (track.artistList.isEmpty()) {
            artistNameKey(track.artists) in blockedArtistNames
        } else {
            track.artistList.any { blocks(it.id, it.name) }
        }

    fun allows(track: Track): Boolean =
        !(hideExplicit && track.explicit) && !(hideVideo && track.isVideo) && !blocksArtistOf(track)

    /** A saved song. It does not say whether it is a video, so [hideVideo] cannot apply. */
    fun allows(song: Song): Boolean =
        !(hideExplicit && song.song.explicit) && song.artists.none { it.blockedAt != null || blocks(it.id, it.name) }
}

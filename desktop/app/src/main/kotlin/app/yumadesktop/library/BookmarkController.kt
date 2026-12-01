/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from the library buttons of app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/
 * album/AlbumViewModel.kt and artist/ArtistScreen.kt @ 525b6cf.
 */
package app.yumadesktop.library

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.data.db.entities.ArtistEntity
import app.yumadesktop.sync.YtmWriteBack
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.pages.AlbumPage

/**
 * Albums saved to the library and artists subscribed to. Saved on this computer, and sent to
 * the signed-in account.
 */
class BookmarkController(
    private val database: MusicDatabase,
    private val jobs: LibraryJobs,
    private val writeBack: YtmWriteBack? = null,
) {
    fun albumSaved(albumId: String): Flow<Boolean> =
        database.album(albumId).map { it?.album?.bookmarkedAt != null }.distinctUntilChanged()

    fun artistSaved(artistId: String): Flow<Boolean> =
        database.artist(artistId).map { it?.artist?.bookmarkedAt != null }.distinctUntilChanged()

    /** Saves the album (with its songs) to the library, or takes it out. Returns at once. */
    fun toggleAlbum(page: AlbumPage): Job =
        jobs.launch("save the album ${page.album.browseId}") {
            database.insert(page) // does nothing when the album is here already
            val saved = database.album(page.album.browseId).first()?.album ?: return@launch
            database.update(saved.localToggleLike())
            writeBack?.albumChanged(page.album.browseId)
        }

    /** Subscribes to the artist, or stops. Returns at once. */
    fun toggleArtist(artist: ArtistItem): Job =
        jobs.launch("save the artist ${artist.id}") {
            database.withTransaction {
                val saved =
                    getArtistById(artist.id) ?: run {
                        insert(
                            ArtistEntity(
                                id = artist.id,
                                name = artist.title,
                                thumbnailUrl = artist.thumbnail,
                                channelId = artist.channelId,
                            ),
                        )
                        getArtistById(artist.id)
                    } ?: return@withTransaction
                update(
                    saved.localToggleLike().copy(
                        thumbnailUrl = saved.thumbnailUrl ?: artist.thumbnail,
                        channelId = saved.channelId ?: artist.channelId,
                    ),
                )
            }
            writeBack?.artistChanged(artist.id)
        }
}

/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */
// Ported from app/src/main/kotlin/moe/rukamori/archivetune/artist/ArtistBlockRepository.kt
// and ArtistBlockUseCases.kt @ 525b6cf
package app.yumadesktop.library

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.data.db.entities.ArtistEntity
import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import java.time.LocalDateTime

data class ArtistBlockRequest(
    val id: String,
    val name: String,
    val blocked: Boolean,
    val channelId: String? = null,
    val thumbnailUrl: String? = null,
)

/** Blocking and unblocking artists. Kept on the artist's row, as on Android. */
class ArtistBlockController(
    private val database: MusicDatabase,
    private val jobs: LibraryJobs,
    private val notices: Notices? = null,
) {
    /** The blocked artists, by name. */
    val blocked: Flow<List<ArtistEntity>> get() = database.blockedArtists()

    fun setBlocked(request: ArtistBlockRequest): Job {
        require(request.id.isNotBlank())
        require(request.name.isNotBlank())
        return jobs.launch("block or unblock the artist ${request.id}") {
            database.withTransaction {
                val current = getArtistById(request.id)
                val updated =
                    (
                        current ?: ArtistEntity(
                            id = request.id,
                            name = request.name,
                            channelId = request.channelId,
                            thumbnailUrl = request.thumbnailUrl,
                        )
                    ).copy(
                        name = request.name,
                        channelId = request.channelId ?: current?.channelId,
                        thumbnailUrl = request.thumbnailUrl ?: current?.thumbnailUrl,
                        blockedAt = if (request.blocked) LocalDateTime.now() else null,
                    )
                upsert(updated)
            }
            if (request.blocked) notices?.show(Notice.ArtistBlocked(request.name))
        }
    }

    fun block(
        id: String,
        name: String,
        thumbnailUrl: String? = null,
    ): Job = setBlocked(ArtistBlockRequest(id, name, blocked = true, thumbnailUrl = thumbnailUrl))

    fun unblock(artist: ArtistEntity): Job = setBlocked(ArtistBlockRequest(artist.id, artist.name, blocked = false))
}

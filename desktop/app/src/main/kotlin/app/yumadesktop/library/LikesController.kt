/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.library

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.player.Track
import app.yumadesktop.sync.YtmWriteBack
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** The liked songs. Saved on this computer, and sent to the signed-in account (task 4.5). */
class LikesController(
    private val database: MusicDatabase,
    private val jobs: LibraryJobs,
    private val writeBack: YtmWriteBack? = null,
    /** Told the id of a song that got a like here, before the like is sent on. */
    private val liking: suspend (String) -> Unit = {},
) {
    /** Ids of the liked songs, for the heart buttons. Only read while something shows them. */
    val likedIds: StateFlow<Set<String>> by lazy {
        database
            .likedSongIds()
            .map { it.toSet() }
            .stateIn(jobs.scope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), emptySet())
    }

    /**
     * Told when a song is liked here, in this app; likes brought over by sync do not come this
     * way. For "download songs I like" (task 9.8).
     */
    @Volatile
    var onLiked: suspend (Track) -> Unit = {}

    /** Likes the song; one that is liked already stays so. Returns at once. */
    fun like(track: Track): Job =
        jobs.launch("like ${track.id}") {
            if (database.getSongById(track.id)?.song?.liked != true) toggle(track).join()
        }

    /** Likes the song, or removes the like. Returns at once. */
    fun toggle(track: Track): Job =
        jobs.launch("save the like of ${track.id}") {
            var likedNow = false
            database.withTransaction {
                val saved =
                    getSongById(track.id) ?: run {
                        insert(track.toMediaMetadata())
                        getSongById(track.id)
                    }
                // As upstream: a like also puts the song in the library, and removing it keeps it there.
                saved?.song?.localToggleLike()?.let {
                    update(it)
                    likedNow = it.liked
                }
            }
            if (likedNow) liking(track.id)
            writeBack?.likeChanged(track.id)
            if (likedNow) onLiked(track)
        }

    private companion object {
        const val STOP_AFTER_MS = 5_000L
    }
}

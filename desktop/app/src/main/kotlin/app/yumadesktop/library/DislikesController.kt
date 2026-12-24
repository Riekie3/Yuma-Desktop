/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * GPL-3.0 License | Contributors: see git history
 *
 * Follows app/src/main/kotlin/re/muwmix/yuma/utils/DislikeStore.kt and dislikeSong of
 * utils/SyncLikes.kt @ dc1ff381.
 */
package app.yumadesktop.library

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.player.Track
import app.yumadesktop.settings.DislikedSongIdsKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.sync.YtmWriteBack
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * The disliked songs. Saved on this computer, and sent to the signed-in account like a like. The
 * player passes over them (see `DislikeSkipper`).
 */
class DislikesController(
    private val database: MusicDatabase,
    private val settings: SettingsStore,
    private val jobs: LibraryJobs,
    private val writeBack: YtmWriteBack? = null,
    private val notices: Notices? = null,
    /** To put a like back when a dislike is undone. */
    private val likeAgain: (Track) -> Job,
) {
    val ids: StateFlow<Set<String>> by lazy {
        settings.observe(DislikedSongIdsKey, emptySet()).stateIn(jobs.scope, SharingStarted.Eagerly, emptySet())
    }

    /**
     * The disliked songs by title. One whose details were never saved here has a blank title,
     * and comes last.
     */
    val tracks: Flow<List<Track>>
        get() =
            ids.map { wanted ->
                val saved = wanted.chunked(QUERY_SIZE).flatMap { database.getSongsByIds(it) }.map { it.toTrack() }
                val nameless = (wanted - saved.map { it.id }.toSet()).sorted().map { Track(it, "", "") }
                saved.sortedBy { it.title.lowercase() } + nameless
            }

    /** Dislikes the song, or takes the dislike away. Returns at once. */
    fun toggle(track: Track): Job =
        jobs.launch("save the dislike of ${track.id}") {
            if (track.id in saved()) remove(track.id) else add(track)
        }

    /** A song that is liked now is not disliked any more; the like replaces the rating online. */
    suspend fun forget(songId: String) {
        if (songId in saved()) store(songId, disliked = false)
    }

    private suspend fun saved(): Set<String> = settings.get(DislikedSongIdsKey).orEmpty()

    private suspend fun add(track: Track) {
        var wasLiked = false
        database.withTransaction {
            // Saved even if never played, so that the list of disliked songs can name it.
            val saved =
                getSongById(track.id) ?: run {
                    insert(track.toMediaMetadata())
                    getSongById(track.id)
                }
            val song = saved?.song ?: return@withTransaction
            if (!song.liked && !song.likedYtm && !song.likedSpotify) return@withTransaction
            update(song.copy(liked = false, likedYtm = false, likedSpotify = false, likedDate = null))
            wasLiked = true
        }
        if (!store(track.id, disliked = true)) return
        send(track.id)
        notices?.show(Notice.Disliked { undo(track, wasLiked) })
    }

    private suspend fun remove(songId: String) {
        if (store(songId, disliked = false)) send(songId)
    }

    private fun undo(
        track: Track,
        wasLiked: Boolean,
    ) {
        jobs.launch("undo the dislike of ${track.id}") {
            remove(track.id)
            if (wasLiked) likeAgain(track).join()
        }
    }

    private suspend fun store(
        songId: String,
        disliked: Boolean,
    ): Boolean {
        val stored =
            settings.edit {
                val before = it[DislikedSongIdsKey].orEmpty()
                it[DislikedSongIdsKey] = if (disliked) before + songId else before - songId
            }
        if (!stored) notices?.show(Notice.SaveFailed)
        return stored
    }

    private fun send(songId: String) {
        writeBack?.dislikeChanged(songId) { songId in saved() }
    }

    private companion object {
        const val QUERY_SIZE = 900
    }
}

/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/playlistcopy/PlaylistCopier.kt
 * and PlaylistCopyManager.kt @ 525b6cf: read the Spotify playlist, find each song on YouTube
 * Music (a song found before is not searched again), write the playlist, and report what could
 * not be matched. A retry adds only the songs missing from the playlist already made.
 */
package app.yumadesktop.playlistcopy

import app.yumadesktop.platform.Log
import app.yumadesktop.spotify.SpotifySong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import app.yumadesktop.player.Track

/** The songs of a Spotify playlist, in order. Throws when it cannot be read. */
fun interface SpotifyPlaylistReader {
    suspend fun read(playlistId: String): List<SpotifySong>
}

class PlaylistCopier(
    private val reader: SpotifyPlaylistReader,
    private val resolve: suspend (SpotifySong) -> Track?,
    private val writer: PlaylistCopyWriter,
    private val concurrency: Int = CopySearchesAtOnce,
) {
    /** Copies, reporting progress. Never throws except when cancelled: a problem is a [PlaylistCopyState.Failure]. */
    suspend fun copy(
        request: PlaylistCopyRequest,
        onProgress: (PlaylistCopyProgress) -> Unit = {},
    ): PlaylistCopyState =
        try {
            copyOrThrow(request, onProgress)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // The kind of error only: its message could quote an answer from a service.
            Log.w("playlistcopy", "Copy failed: ${error.javaClass.simpleName}")
            PlaylistCopyState.Failure()
        }

    private suspend fun copyOrThrow(
        request: PlaylistCopyRequest,
        onProgress: (PlaylistCopyProgress) -> Unit,
    ): PlaylistCopyState {
        onProgress(PlaylistCopyProgress(PlaylistCopyStage.READING))
        val songs = reader.read(request.source.playlistId)
        val found =
            matchSpotifySongs(songs, resolve, concurrency) { completed ->
                onProgress(PlaylistCopyProgress(PlaylistCopyStage.MATCHING, completed, songs.size))
            }
        if (found.matched.isEmpty()) return PlaylistCopyState.Failure(found.failed)

        onProgress(PlaylistCopyProgress(PlaylistCopyStage.WRITING, total = found.matched.size))
        val thumbnailUrl = request.source.thumbnailUrl
        val destination = request.destination
        val written =
            when (destination) {
                is PlaylistCopyDestination.NewYouTube -> writer.createYouTube(destination.name, thumbnailUrl, found.matched)
                is PlaylistCopyDestination.NewLocal -> writer.createLocal(destination.name, thumbnailUrl, found.matched)
                is PlaylistCopyDestination.Existing -> writer.append(destination.playlistId, found.matched)
            }
        val name =
            when (destination) {
                is PlaylistCopyDestination.NewYouTube -> destination.name
                is PlaylistCopyDestination.NewLocal -> destination.name
                is PlaylistCopyDestination.Existing -> request.source.name
            }
        return PlaylistCopyState.Success(PlaylistCopyResult(written.playlistId, name, songs.size, written.added, found.failed))
    }
}

/**
 * Runs one copy at a time and tells how it goes ([state]). A new copy, or [dismiss], stops the
 * one under way, and its late news is ignored.
 */
class PlaylistCopyController(
    private val copier: PlaylistCopier,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private var job: Job? = null
    private var generation = 0
    private var lastRequest: PlaylistCopyRequest? = null
    private val mutableState = MutableStateFlow<PlaylistCopyState>(PlaylistCopyState.Idle)

    val state: StateFlow<PlaylistCopyState> = mutableState.asStateFlow()

    fun start(request: PlaylistCopyRequest) {
        synchronized(lock) {
            job?.cancel()
            val current = ++generation
            lastRequest = request
            mutableState.value = PlaylistCopyState.Running(PlaylistCopyProgress(PlaylistCopyStage.READING))
            job =
                scope.launch {
                    val outcome = copier.copy(request) { progress -> publish(current, PlaylistCopyState.Running(progress)) }
                    synchronized(lock) {
                        if (current != generation) return@launch
                        if (outcome is PlaylistCopyState.Success) {
                            // A retry fills this playlist, not a second one.
                            lastRequest = request.copy(destination = PlaylistCopyDestination.Existing(outcome.result.playlistId))
                        }
                        mutableState.value = outcome
                    }
                }
        }
    }

    /** Tries again: after a failure the same copy, after a success only what was missing. */
    fun retry() {
        val request = synchronized(lock) { lastRequest } ?: return
        start(request)
    }

    /** Stops the copy and clears the report. */
    fun dismiss() {
        synchronized(lock) {
            job?.cancel()
            job = null
            generation++
            mutableState.value = PlaylistCopyState.Idle
        }
    }

    private fun publish(
        current: Int,
        state: PlaylistCopyState,
    ) {
        synchronized(lock) { if (current == generation) mutableState.value = state }
    }

    override fun close() {
        scope.cancel()
    }
}

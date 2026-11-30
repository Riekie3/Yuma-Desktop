/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 *
 * The rules follow app/src/main/kotlin/moe/rukamori/archivetune/playback/history/ @ 525b6cf:
 * a play is saved once the song has really played for the "history duration" (30 s unless set
 * otherwise); when the play ends, the saved time is updated and added to the song's total.
 */
package app.yumadesktop.history

import app.yumadesktop.platform.Log
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerState
import app.yumadesktop.player.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class HistorySettings(
    val paused: Boolean = false,
    val afterMs: Long = 30_000,
)

/** Where plays are saved. */
interface HistoryStore {
    /** Saves a new play and returns its id, or null when it was not saved. */
    suspend fun add(
        track: Track,
        playedMs: Long,
    ): Long?

    /** The play saved as [eventId] is over; it lasted [playedMs] in all. */
    suspend fun finish(
        eventId: Long,
        songId: String,
        playedMs: Long,
    )
}

/**
 * Watches the player and records what was listened to. Only time spent actually playing counts:
 * not pauses, loading or the parts jumped over. A retry of a failing song is the same play.
 */
class HistoryRecorder(
    states: Flow<PlayerState>,
    private val store: HistoryStore,
    settings: Flow<HistorySettings>,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) : AutoCloseable {
    private class Play(
        val number: Int,
        val track: Track,
    ) {
        private var playedBeforeMs = 0L
        private var playingSinceMs: Long? = null
        var eventId: Long? = null
        var finished = false

        fun playedMs(now: Long): Long = playedBeforeMs + (playingSinceMs?.let { now - it } ?: 0)

        fun setPlaying(
            playing: Boolean,
            now: Long,
        ) {
            if (playing == (playingSinceMs != null)) return
            if (playing) {
                playingSinceMs = now
            } else {
                playedBeforeMs = playedMs(now)
                playingSinceMs = null
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()

    // Guarded by [mutex].
    private var play: Play? = null
    private var config = HistorySettings()

    private val watching =
        scope.launch {
            states.combine(settings) { state, chosen -> state to chosen }.collectLatest { (state, chosen) ->
                val current = mutex.withLock { follow(state, chosen) } ?: return@collectLatest
                if (current.finished || chosen.paused || state.status != PlaybackStatus.PLAYING) return@collectLatest
                val left = mutex.withLock { if (current.eventId != null) null else chosen.afterMs - current.playedMs(clock()) }
                if (left == null) return@collectLatest
                delay(left.coerceAtLeast(0)) // cancelled by the next change of the player
                mutex.withLock { record(current) }
            }
        }

    /** Must be called holding [mutex]. Returns the play the player is now on. */
    private suspend fun follow(
        state: PlayerState,
        chosen: HistorySettings,
    ): Play? {
        config = chosen
        val now = clock()
        val old = play
        if (old != null && (old.number != state.playNumber || old.track.id != state.track?.id)) {
            finish(old, now)
            play = null
        }
        val track = state.track ?: return null
        val current = play ?: Play(state.playNumber, track).also { play = it }
        if (!current.finished) {
            current.setPlaying(state.status == PlaybackStatus.PLAYING, now)
            if (state.status == PlaybackStatus.ENDED) finish(current, now)
        }
        return current
    }

    /** Must be called holding [mutex]. Saves the play if it has lasted long enough. */
    private suspend fun record(current: Play) {
        val played = current.playedMs(clock())
        if (current.eventId != null || current.finished || config.paused || played < config.afterMs) return
        // Not cancellable: the id of a half-saved play would be lost.
        writing("save a play") { current.eventId = store.add(current.track, played) }
    }

    /** Must be called holding [mutex]. */
    private suspend fun finish(
        ending: Play,
        now: Long,
    ) {
        if (ending.finished) return
        ending.setPlaying(false, now)
        record(ending) // it may have crossed the line at the very end
        ending.finished = true
        val id = ending.eventId ?: return
        writing("update a play") { store.finish(id, ending.track.id, ending.playedMs(now)) }
    }

    private suspend fun writing(
        what: String,
        block: suspend () -> Unit,
    ) = withContext(NonCancellable) {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e("history", "Could not $what", error)
        }
    }

    /** The app is closing: saves the play that is going on. Call before the database closes. */
    override fun close() {
        watching.cancel() // a write under way still ends: it holds the lock until it has
        runBlocking {
            withTimeoutOrNull(CLOSE_WAIT_MS) { mutex.withLock { play?.let { finish(it, clock()) } } }
        }
        scope.cancel()
    }

    private companion object {
        const val CLOSE_WAIT_MS = 3_000L
    }
}

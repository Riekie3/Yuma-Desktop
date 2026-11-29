/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/playback/host/SleepTimer.kt @ 525b6cf
 * Desktop changes: works on PlayerController, and fades the sound out over the last 10 seconds.
 */
package app.yumadesktop.player

import app.yumadesktop.platform.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

sealed interface SleepState {
    data object Off : SleepState

    /** Pauses when [remainingMs] has passed. */
    data class Counting(
        val remainingMs: Long,
    ) : SleepState

    /** Pauses when the playing song ends. */
    data object EndOfSong : SleepState
}

/** Pauses the music later. Every action returns at once. */
class SleepTimer(
    private val player: PlayerController,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {
    // One thing at a time: an old timer can never turn the sound down after a new choice.
    private val scope = CoroutineScope(SupervisorJob() + dispatcher.limitedParallelism(1))
    private var job: Job? = null
    private var choice = 0

    private val mutableState = MutableStateFlow<SleepState>(SleepState.Off)
    val state: StateFlow<SleepState> = mutableState.asStateFlow()

    /** Pauses in [minutes] minutes, whether or not music is playing then. */
    fun start(minutes: Int) =
        change {
            val end = now() + minutes * 60_000L
            Log.i(TAG, "Pausing in $minutes min")
            mutableState.value = SleepState.Counting(minutes * 60_000L)
            job =
                scope.launch {
                    while (true) {
                        val remaining = end - now()
                        if (remaining <= 0) break
                        mutableState.value = SleepState.Counting(remaining)
                        player.setFade(fadeFor(remaining))
                        // Once a second is enough until the fade starts.
                        delay(if (remaining > FADE_MS) minOf(1_000L, remaining - FADE_MS + 1) else FADE_STEP_MS)
                    }
                    player.pause()
                    finish()
                }
        }

    fun stopAtEndOfSong() =
        change {
            val mine = choice
            Log.i(TAG, "Pausing at the end of this song")
            player.pauseWhenSongEnds { scope.launch { if (mine == choice) finish() } }
            mutableState.value = SleepState.EndOfSong // shown once it is really set
            job =
                scope.launch {
                    combine(player.positionMs, player.durationMs) { position, duration ->
                        duration?.let { it - position }
                    }.collect { remaining -> player.setFade(remaining?.let(::fadeFor) ?: 1f) }
                }
        }

    fun cancel() = change {}

    private fun change(start: () -> Unit) {
        scope.launch {
            choice++
            job?.cancel()
            player.pauseWhenSongEnds(null)
            player.setFade(1f)
            mutableState.value = SleepState.Off
            start()
        }
    }

    /** The timer has done its work: the next play is at full volume again. */
    private fun finish() {
        choice++
        job?.cancel()
        player.setFade(1f)
        mutableState.value = SleepState.Off
        Log.i(TAG, "Paused by the sleep timer")
    }

    override fun close() = scope.cancel()

    companion object {
        private const val TAG = "sleep"

        /** The sound fades out over this long before the pause. */
        const val FADE_MS = 10_000L
        private const val FADE_STEP_MS = 100L

        internal fun fadeFor(remainingMs: Long): Float = (remainingMs.toFloat() / FADE_MS).coerceIn(0f, 1f)
    }
}

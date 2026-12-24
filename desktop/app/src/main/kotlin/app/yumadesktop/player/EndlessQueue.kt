/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */
// Ported from app/src/main/kotlin/re/muwmix/yuma/playback/queue/QueueAutomixController.kt @ dc1ff381
package app.yumadesktop.player

import app.yumadesktop.platform.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Music that does not stop: while something plays and the queue is nearly over, songs like the
 * last one are added to its end. Not with repeat on, and not while a long list is still arriving.
 */
class EndlessQueue(
    private val player: PlayerController,
    /** The songs YouTube Music would play after the song with this id. */
    private val similar: suspend (String) -> List<Track>,
    enabled: Flow<Boolean>,
    /** True while the rest of a list is still being added to the queue. */
    private val busy: StateFlow<Boolean> = MutableStateFlow(false),
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    /** Songs already asked about, for the queue they were in. */
    private val asked = HashSet<Pair<Int, String>>()

    init {
        scope.launch {
            combine(
                enabled,
                busy,
                player.queue.state,
                player.state.map { it.playRequested }.distinctUntilChanged(),
            ) { on, filling, _, playing -> on && !filling && playing }
                // One request at a time: the next look happens after this one has finished.
                .collect { if (it) topUp() }
        }
    }

    private suspend fun topUp() {
        val songs = player.queue.state.value
        val current = songs.current ?: return
        if (busy.value || songs.repeat != RepeatMode.OFF) return
        if (songs.entries.lastIndex - songs.currentIndex > SONGS_LEFT) return
        val number = player.queueNumber
        // The last song first, so the music moves on from where the list ends. The playing one
        // is tried when that brings nothing new.
        for (seed in listOf(songs.entries.last().track.id, current.track.id).distinct()) {
            if (!asked.add(number to seed)) continue
            val found =
                try {
                    similar(seed)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("player", "No similar songs: ${e.javaClass.simpleName}")
                    // Asked again at the next change, when the network may be back.
                    asked.remove(number to seed)
                    return
                }
            if (player.addSimilar(found, number) > 0) return
        }
    }

    override fun close() = scope.cancel()

    private companion object {
        /** More are asked for when no more than this many songs follow the playing one. */
        const val SONGS_LEFT = 2
    }
}

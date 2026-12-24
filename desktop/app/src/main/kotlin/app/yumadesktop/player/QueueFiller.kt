/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import app.yumadesktop.platform.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/**
 * Plays a list that arrives in parts: a long playlist read page by page, or Spotify songs found
 * one at a time. The first part plays; the rest joins the end of the queue as it comes, until
 * something else is played.
 */
class QueueFiller(
    private val player: PlayerController,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var job: Job? = null

    private val mutableFilling = MutableStateFlow(false)

    /** True while parts of a list are still on their way. */
    val filling: StateFlow<Boolean> = mutableFilling.asStateFlow()

    /**
     * Plays the first part of [parts], starting at [startIndex] in it. [onNothing] is called if
     * no part held a song.
     */
    @Synchronized
    fun play(
        parts: Flow<List<Track>>,
        startIndex: Int = PlayerController.FROM_START,
        onNothing: () -> Unit = {},
    ): Job {
        job?.cancel()
        // Nothing may start if another list is chosen while the first part is on its way.
        val before = player.queueNumber
        mutableFilling.value = true
        val started =
            scope.launch {
                var number: Int? = null
                var replaced = false
                try {
                    parts
                        .filter { it.isNotEmpty() }
                        .takeWhile { part ->
                            val mine = number
                            val stillOurs =
                                if (mine == null) {
                                    number = player.playIfUnchanged(before, part, startIndex)
                                    number != null
                                } else {
                                    player.addToQueue(part, mine)
                                }
                            replaced = !stillOurs
                            stillOurs
                        }.collect {}
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("player", "The rest of a list could not be read: ${e.javaClass.simpleName}")
                }
                if (number == null && !replaced) onNothing()
            }
        job = started
        started.invokeOnCompletion { synchronized(this) { if (job === started) mutableFilling.value = false } }
        return started
    }

    override fun close() = scope.cancel()
}

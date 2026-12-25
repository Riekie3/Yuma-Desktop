/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import app.yumadesktop.player.PlayerEngine
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow

/** How often the place in the song is passed on. The window works out the rest by itself. */
private const val PLACE_EVERY_MS = 100L

/**
 * [engine], but whoever follows the place in the song hears of it at most ten times a second.
 * libmpv reports it with every piece of sound, and each report wakes half a dozen tasks (skipping,
 * sleep timer, crossfade, the window's clock) for a few milliseconds of music.
 */
internal class CalmEngine(
    private val engine: PlayerEngine,
) : PlayerEngine by engine {
    override val positionMs: StateFlow<Long> = CalmFlow(engine.positionMs, PLACE_EVERY_MS)
}

/** [value] is always the newest; only [collect] takes its time. The last value always arrives. */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class CalmFlow<T>(
    private val source: StateFlow<T>,
    private val everyMs: Long,
) : StateFlow<T> by source {
    override suspend fun collect(collector: FlowCollector<T>): Nothing =
        source.collect {
            collector.emit(it)
            delay(everyMs)
        }
}

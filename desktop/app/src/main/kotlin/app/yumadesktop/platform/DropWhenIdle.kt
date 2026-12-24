/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.platform

import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Something big that is made when first asked for, kept while it is in use, and let go once
 * nobody has asked for it for [idle]. [dropped] runs after that, on [scope].
 */
class DropWhenIdle<T : Any>(
    private val idle: Duration,
    private val scope: CoroutineScope,
    private val dropped: () -> Unit = {},
    private val make: () -> T,
) {
    private var value: T? = null
    private var countdown: Job? = null
    private var asked = 0L

    /** True while there is one in memory. */
    val held: Boolean
        @Synchronized get() = value != null

    @Synchronized
    fun get(): T {
        val ready = value ?: make().also { value = it }
        countdown?.cancel()
        val turn = ++asked
        countdown =
            scope.launch {
                delay(idle)
                if (letGo(turn)) dropped()
            }
        return ready
    }

    /** Lets go, unless it has been asked for again since [turn]. */
    @Synchronized
    private fun letGo(turn: Long): Boolean {
        if (turn != asked) return false
        value = null
        return true
    }
}

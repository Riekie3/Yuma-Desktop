/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.produceState
import kotlinx.coroutines.flow.Flow
import org.jetbrains.skiko.GraphicsApi

/*
 * Keeping the window cheap to draw: nothing for a window nobody can see, and less when there is
 * no graphics chip to do it.
 */

/** False while the window is minimised. */
val LocalWindowSeen = compositionLocalOf { true }

/**
 * The latest of this flow, followed only while the window can be seen: a minimised window would
 * otherwise be redrawn at every step of the song. It catches up as soon as it is back.
 */
@Composable
fun <T> Flow<T>.collectWhileSeen(initial: T): State<T> {
    val seen = LocalWindowSeen.current
    return produceState(initial, this, seen) {
        if (seen) collect { value = it }
    }
}

/** True when the window is painted without the graphics chip. */
fun isDrawnByProcessor(api: GraphicsApi): Boolean = api == GraphicsApi.SOFTWARE_FAST || api == GraphicsApi.SOFTWARE_COMPAT

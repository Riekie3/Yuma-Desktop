/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import app.yumadesktop.library.SpeedDialPin
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.pin_to_speed_dial
import app.yumadesktop.resources.remove_from_speed_dial
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource

@Composable
fun isPinned(pin: SpeedDialPin): Boolean {
    val library = LocalLibrary.current ?: return false
    val pinned by
        remember(library, pin) { library.speedDial.current.map { pin in it }.distinctUntilChanged() }
            .collectAsState(pin in library.speedDial.current.value)
    return pinned
}

/** "Pin to speed dial", or "Remove from speed dial" for what is pinned. */
@Composable
fun pinLabel(pin: SpeedDialPin): String =
    stringResource(if (isPinned(pin)) Res.string.remove_from_speed_dial else Res.string.pin_to_speed_dial)

/** Right-clicking [content] pins [pin] to speed dial or unpins it. */
@Composable
fun PinMenu(
    pin: SpeedDialPin,
    content: @Composable () -> Unit,
) {
    val library = LocalLibrary.current
    if (library == null) {
        content()
        return
    }
    val label = pinLabel(pin)
    YumaMenu({ listOf(MenuAction(label) { library.speedDial.toggle(pin) }) }, content)
}

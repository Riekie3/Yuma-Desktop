/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop

import app.yumadesktop.platform.Log
import app.yumadesktop.player.PlayerController
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.ShellState
import kotlinx.coroutines.delay
import java.awt.Component
import java.awt.Container
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent
import java.awt.event.InputEvent
import javax.swing.SwingUtilities

/**
 * Check run for task 2.7 (`-Dyuma.smokeKeys=true` with smokePlay): hands key events straight to
 * this app's own window (never the system keyboard, so no other program can receive them) and
 * logs what changed. Runs on the real window, through the real shortcut handler.
 */
internal suspend fun smokeKeys(
    window: Container,
    player: PlayerController,
    navigator: Navigator,
    shell: ShellState,
) {
    val target = keyTarget(window) ?: return Log.w("keys", "No component takes keys")

    fun state() =
        "playing=${player.state.value.showsPause} pos=${player.positionMs.value / 1000}s " +
            "vol=${(player.volume.value * 100).toInt()} song=${player.queue.state.value.currentIndex} " +
            "queueOpen=${shell.queueOpen} playerOpen=${shell.playerOpen} page=${navigator.current.key} " +
            "typing=${shell.textFieldFocused}"

    suspend fun press(
        name: String,
        code: Int,
        ctrl: Boolean = false,
        wait: Long = 1_500,
    ) {
        val modifiers = if (ctrl) InputEvent.CTRL_DOWN_MASK else 0
        val before = state()
        SwingUtilities.invokeLater {
            for (id in listOf(KeyEvent.KEY_PRESSED, KeyEvent.KEY_RELEASED)) {
                val event = KeyEvent(target, id, System.currentTimeMillis(), modifiers, code, KeyEvent.CHAR_UNDEFINED)
                KeyboardFocusManager.getCurrentKeyboardFocusManager().redispatchEvent(target, event)
            }
        }
        delay(wait)
        Log.i("keys", "$name | before: $before | after: ${state()}")
    }

    // -Dyuma.smokeQuiet: silent, with the window moved off the screen.
    val quiet = System.getProperty("yuma.smokeQuiet") != null
    if (quiet) SwingUtilities.invokeLater { (window as? java.awt.Window)?.setLocation(-30_000, 0) }
    player.setVolume(if (quiet) 0f else 0.2f) // low: this check may be heard
    delay(4_000)
    press("Space", KeyEvent.VK_SPACE)
    press("Space again", KeyEvent.VK_SPACE)
    press("Right", KeyEvent.VK_RIGHT, wait = 300)
    press("Left", KeyEvent.VK_LEFT, wait = 300)
    press("Up", KeyEvent.VK_UP, wait = 300)
    press("Down", KeyEvent.VK_DOWN, wait = 300)
    press("Ctrl+Right", KeyEvent.VK_RIGHT, ctrl = true, wait = 4_000)
    press("Ctrl+Left", KeyEvent.VK_LEFT, ctrl = true, wait = 4_000)
    press("Ctrl+Q", KeyEvent.VK_Q, ctrl = true)
    press("Ctrl+Q again", KeyEvent.VK_Q, ctrl = true)
    press("Ctrl+L", KeyEvent.VK_L, ctrl = true)
    press("Ctrl+L again", KeyEvent.VK_L, ctrl = true)
    press("Ctrl+L for the player", KeyEvent.VK_L, ctrl = true)
    press("Escape closes the player", KeyEvent.VK_ESCAPE)
    press("Ctrl+F", KeyEvent.VK_F, ctrl = true)
    press("Space while typing", KeyEvent.VK_SPACE)
    press("Up while typing", KeyEvent.VK_UP, wait = 300)
    press("Ctrl+Right while typing", KeyEvent.VK_RIGHT, ctrl = true)
    press("Escape", KeyEvent.VK_ESCAPE)
    press("Escape", KeyEvent.VK_ESCAPE)
    press("Space after leaving the box", KeyEvent.VK_SPACE)
    player.setVolume(0f)
    Log.i("keys", "done")
}

/** The component inside the window that Compose listens on. */
private fun keyTarget(component: Component): Component? {
    if (component.keyListeners.isNotEmpty()) return component
    return (component as? Container)?.components?.firstNotNullOfOrNull { keyTarget(it) }
}

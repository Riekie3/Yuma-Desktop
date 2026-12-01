/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.queue

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.InternalComposeUiApi
import app.yumadesktop.AppContent
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.testTracks
import app.yumadesktop.player.waitFor
import app.yumadesktop.renderToPng
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.ShellState
import app.yumadesktop.ui.shell.handleShortcut
import app.yumadesktop.ui.theme.ThemeSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/** The queue panel with a fake player (runs offline). Songs are named a, b, c… */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class QueuePanelTest {
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val shell = ShellState()
    private val navigator = Navigator()

    @After
    fun tearDown() = player.close()

    private val order: String
        get() = player.queue.state.value.entries.joinToString("") { it.track.id }

    private val playing: String?
        get() = player.queue.state.value.current?.track?.id

    private fun ctrlQ() = KeyEvent(key = Key.Q, type = KeyEventType.KeyDown, isCtrlPressed = true)

    private fun withQueue(
        songs: String = "abcde",
        start: Int = 0,
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = 1100, height = 700) {
        setContent { AppContent(ThemeSettings(), navigator, player = player, shell = shell) }
        if (songs.isNotEmpty()) {
            player.play(testTracks(songs), start)
            waitFor("playing") { engine.loads.isNotEmpty() }
        }
        runOnIdle { assertTrue(handleShortcut(ctrlQ(), navigator, onQueue = shell::toggleQueue)) }
        waitForIdle()
        block()
    }

    /** The row bounds, top to bottom as they are on screen. */
    private fun ComposeUiTest.rows() =
        onAllNodesWithTag("queue-row").fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.top }

    private fun ComposeUiTest.row(title: String) = onNode(hasTestTag("queue-row") and hasText(title))

    /** Presses on row [from] and drags it onto row [to], moving in small steps like a hand does. */
    private fun ComposeUiTest.drag(
        from: Int,
        to: Int,
    ) {
        val bounds = rows()
        val start = Offset(bounds[from].left + 20f, bounds[from].center.y)
        val distance = bounds[to].center.y - bounds[from].center.y
        val steps = 16
        onRoot().performMouseInput {
            moveTo(start)
            press()
        }
        repeat(steps) {
            onRoot().performMouseInput { moveBy(Offset(0f, distance / steps), delayMillis = 20) }
            waitForIdle()
        }
        onRoot().performMouseInput { release() }
        waitForIdle()
    }

    @Test
    fun ctrlQAndTheButtonOpenAndCloseTheQueue() =
        withQueue {
            onNodeWithTag("queue-panel").assertExists()
            assertEquals(5, rows().size)
            runOnIdle { handleShortcut(ctrlQ(), navigator, onQueue = shell::toggleQueue) }
            waitForIdle()
            onNodeWithTag("queue-panel").assertDoesNotExist()
            onNodeWithTag("queue-toggle").performClick()
            onNodeWithTag("queue-panel").assertExists()
            onNodeWithTag("queue-close").performClick()
            onNodeWithTag("queue-panel").assertDoesNotExist()
            assertFalse(shell.queueOpen)
        }

    /** The smallest window the app allows, with the queue open (off-screen picture). */
    @Test
    fun fitsTheSmallestWindow() {
        shell.toggleQueue()
        player.play(testTracks("abcde"), 1)
        waitFor("playing") { engine.loads.isNotEmpty() }
        engine.positionMs.value = 70_000
        waitFor("position") { player.positionMs.value == 70_000L }
        val file = File("build/screenshots/queue-900.png").apply { parentFile.mkdirs() }
        renderToPng(file.path, width = 900, height = 600) {
            AppContent(ThemeSettings(DarkMode.OFF), navigator, player = player, shell = shell)
        }
        assertEquals(900, ImageIO.read(file).width)
    }

    @Test
    fun anEmptyQueueSaysSo() =
        withQueue(songs = "") {
            onNodeWithText("The queue is empty. Search for a song and click it to start.").assertExists()
        }

    @Test
    fun clickingARowPlaysThatSong() =
        withQueue {
            onAllNodesWithTag("queue-row")[3].performClick()
            waitFor("d loads") { engine.loads.lastOrNull()?.id == "d" }
            assertEquals("d", playing)
        }

    /** Done check of task 2.5: dragging changes the play order. */
    @Test
    fun draggingARowChangesThePlayOrder() =
        withQueue {
            drag(from = 3, to = 1) // d up to the place after a
            assertEquals("adbce", order)
            assertEquals("the playing song stays", "a", playing)
            // The screen shows the new order too.
            val shown =
                listOf("a", "d", "b", "c", "e").map {
                    row("Song $it").fetchSemanticsNode().boundsInRoot.top
                }
            assertEquals(shown.sorted(), shown)

            onNodeWithTag("next").performClick()
            waitFor("d loads next") { engine.loads.lastOrNull()?.id == "d" }

            drag(from = 4, to = 2) // e up above b
            assertEquals("adebc", order)
            engine.finish() // the song ends: the dragged one follows
            waitFor("e loads next") { engine.loads.lastOrNull()?.id == "e" }
        }

    @Test
    fun draggingDownAndPastThePlayingSongWorks() =
        withQueue(start = 2) {
            drag(from = 0, to = 4)
            assertEquals("bcdea", order)
            assertEquals("c", playing)
            assertEquals("nothing reloaded", 1, engine.loads.size)
        }

    @Test
    fun rightClickPlaysNextOrRemoves() =
        withQueue {
            onAllNodesWithTag("queue-row")[3].performMouseInput { rightClick() }
            onNodeWithText("Play next").performClick()
            waitForIdle()
            assertEquals("adbce", order)

            onAllNodesWithTag("queue-row")[2].performMouseInput { rightClick() }
            onNodeWithText("Remove from queue").performClick()
            waitForIdle()
            assertEquals("adce", order)
            assertEquals("nothing reloaded", 1, engine.loads.size)

            // On the playing song there is no "Play next", and removing it plays the following one.
            onAllNodesWithTag("queue-row")[0].performMouseInput { rightClick() }
            onNodeWithText("Play next").assertDoesNotExist()
            onNodeWithText("Remove from queue").performClick()
            waitFor("d loads") { engine.loads.lastOrNull()?.id == "d" }
            assertEquals("dce", order)
        }
}

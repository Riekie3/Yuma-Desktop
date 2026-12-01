/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.SleepState
import app.yumadesktop.player.SleepTimer
import app.yumadesktop.player.testTracks
import app.yumadesktop.player.waitFor
import app.yumadesktop.renderToPng
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.ui.theme.ThemeSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Task 2.9: the speed and sleep timer buttons of the player bar. */
@OptIn(ExperimentalTestApi::class)
class PlayerMenusUiTest {
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val timer = SleepTimer(player)

    @After
    fun tearDown() {
        timer.close()
        player.close()
    }

    @Test
    fun speedAndSleepAreChosenFromTheirMenus() =
        // The smallest window: every control must still be on screen.
        runDesktopComposeUiTest(width = 900, height = 600) {
            val navigator = Navigator()
            val shell = ShellState()
            player.play(testTracks("ab"))
            waitFor("playing") { player.state.value.status == PlaybackStatus.PLAYING }
            setContent { AppContent(ThemeSettings(), navigator, player = player, shell = shell, sleepTimer = timer) }

            for (tag in listOf("speed", "sleep", "queue-toggle", "mute", "volume-slider")) {
                onNodeWithTag(tag).assertIsDisplayed()
            }
            val volume = onNodeWithTag("volume-slider").fetchSemanticsNode().boundsInRoot
            assert(volume.width >= 60f && volume.right <= 900f) { "volume slider $volume" }

            onNodeWithTag("speed").performClick()
            onNodeWithTag("speed-1.5").performClick()
            waitUntil("speed", 10_000) { engine.speed.value == 1.5f }
            onNodeWithTag("speed").assertIsDisplayed()
            waitUntil("label", 10_000) { onAllNodes(hasText("1.5×")).fetchSemanticsNodes().isNotEmpty() }

            onNodeWithTag("sleep").performClick()
            onNodeWithTag("sleep-15").performClick()
            waitUntil("counting", 10_000) { timer.state.value is SleepState.Counting }
            onNodeWithTag("sleep").performClick()
            waitUntil("title", 10_000) { onAllNodes(hasText("Stops in", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("sleep-off").performClick()
            waitUntil("off", 10_000) { timer.state.value == SleepState.Off }

            onNodeWithTag("sleep").performClick()
            onNodeWithTag("sleep-end-of-song").performClick()
            waitUntil("end of song", 10_000) { timer.state.value == SleepState.EndOfSong }
            onNodeWithTag("sleep").performClick()
            onNodeWithTag("menu-title").assertTextEquals("Stops when this song ends")
            assertEquals("b is next", 0, player.queue.state.value.currentIndex)

            val shot = File("build/screenshots/player-bar-900.png").apply { parentFile.mkdirs() }
            renderToPng(shot.path, width = 900, height = 600) {
                AppContent(ThemeSettings(DarkMode.ON), navigator, player = player, shell = shell, sleepTimer = timer)
            }
        }
}

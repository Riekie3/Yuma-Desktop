/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.ui.theme.YumaTheme
import org.jetbrains.skiko.GraphicsApi
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A minimised window is left alone, and one without a graphics chip is told apart. */
@OptIn(ExperimentalTestApi::class)
class WindowCostsUiTest {
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })

    @After
    fun tearDown() = player.close()

    @Test
    fun theSeekBarStandsStillWhileTheWindowIsMinimisedAndCatchesUp() =
        runDesktopComposeUiTest(width = 600, height = 120) {
            var seen by mutableStateOf(true)
            setContent {
                YumaTheme {
                    CompositionLocalProvider(LocalWindowSeen provides seen) { SeekRow(player, enabled = true) }
                }
            }
            player.play(listOf(Track(id = "song", title = "A Song", artists = "The Examples", durationSeconds = 200)), 0)
            waitUntil("playing", 10_000) { engine.loads.isNotEmpty() }

            fun at(ms: Long) {
                engine.positionMs.value = ms
                waitUntil("position $ms", 10_000) { player.positionMs.value == ms }
                waitForIdle()
            }

            at(5_000)
            onNodeWithTag("position").assertTextEquals("0:05")

            seen = false
            waitForIdle()
            at(42_000)
            onNodeWithTag("position").assertTextEquals("0:05")

            seen = true
            waitForIdle()
            onNodeWithTag("position").assertTextEquals("0:42")
        }

    @Test
    fun onlyTheSoftwareWaysOfDrawingCountAsDrawnByTheProcessor() {
        assertTrue(isDrawnByProcessor(GraphicsApi.SOFTWARE_FAST))
        assertTrue(isDrawnByProcessor(GraphicsApi.SOFTWARE_COMPAT))
        assertFalse(isDrawnByProcessor(GraphicsApi.DIRECT3D))
        assertFalse(isDrawnByProcessor(GraphicsApi.OPENGL))
        assertFalse(isDrawnByProcessor(GraphicsApi.UNKNOWN))
    }
}

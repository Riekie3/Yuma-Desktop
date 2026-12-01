/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.player

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.player.TrackArtist
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.PlayerPane
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.shell.ShellState
import app.yumadesktop.ui.shell.handleEscape
import app.yumadesktop.ui.theme.ThemeSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.GradientPaint
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** Done check of task 5.6 with a fake player and a drawn cover (offline). */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class FullPlayerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val navigator = Navigator()
    private val shell = ShellState()

    @After
    fun tearDown() {
        player.close()
        saved.close()
    }

    /** A colourful picture standing in for a cover. */
    private val cover by lazy {
        val image = BufferedImage(512, 512, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            paint = GradientPaint(0f, 0f, Color(0xE8, 0x5D, 0x75), 512f, 512f, Color(0x2B, 0x6C, 0xB0))
            fillRect(0, 0, 512, 512)
            paint = Color(0xF6, 0xC1, 0x45)
            fillOval(110, 130, 230, 230)
            dispose()
        }
        val file = File(temp.root, "cover.png")
        ImageIO.write(image, "png", file)
        file.toPath().toUri().toString()
    }

    private fun tracks() =
        listOf("Morning Light", "Evening Rain", "Night Drive").mapIndexed { index, title ->
            Track(
                id = "t$index",
                title = title,
                artists = "The Examples, Second Voice",
                thumbnailUrl = cover,
                durationSeconds = 215,
                artistList = listOf(TrackArtist("UCexample", "The Examples"), TrackArtist("LAlocal123", "Second Voice")),
                albumId = "MPREexample",
                albumName = "Blue Hours",
            )
        }

    private fun window(
        width: Int,
        height: Int = 860,
        theme: ThemeSettings = ThemeSettings(DarkMode.OFF),
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = width, height = height) {
        setContent { AppContent(theme, navigator, player = player, shell = shell, library = saved.library) }
        player.play(tracks(), 0)
        waitUntil("playing", 5_000) { engine.loads.isNotEmpty() }
        waitForIdle()
        block()
    }

    private fun ComposeUiTest.waitFor(tag: String) =
        waitUntil(tag, 5_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.bounds(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.screenshot(name: String) {
        File("build/screenshots").mkdirs()
        waitForIdle()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/screenshots/$name.png"))
    }

    private fun ComposeUiTest.escape() =
        runOnIdle { assertTrue(handleEscape(KeyEvent(key = Key.Escape, type = KeyEventType.KeyDown), shell)) }

    @Test
    fun opensFromTheBarWithBothPanesAndEscClosesIt() =
        window(width = 1400) {
            onNodeWithTag("full-player").assertDoesNotExist()
            onNodeWithTag("bar-cover").performClick()
            waitFor("full-player")
            waitFor("backdrop-blur")

            // Cover and controls, then lyrics, then queue, side by side across the window.
            val cover = bounds("full-cover")
            val lyrics = bounds("player-lyrics")
            val queue = bounds("player-queue")
            assertTrue("lyrics right of the cover", lyrics.left >= cover.right)
            assertTrue("queue right of the lyrics", queue.left >= lyrics.right)
            assertTrue("inside the window", queue.right <= 1400f)
            assertTrue("a big cover", cover.width >= 300f)
            assertEquals(3, onAllNodesWithTag("queue-row").fetchSemanticsNodes().size)
            // The controls fit under the cover.
            assertTrue(bounds("full-play-pause").bottom <= 860f)
            assertTrue(bounds("full-volume-slider").bottom <= 860f)
            screenshot("full-player-1400")

            onNodeWithTag("full-next").performClick()
            waitUntil("next song", 5_000) { engine.loads.last().id == "t1" }
            onAllNodesWithTag("queue-row").onFirst().performClick()
            waitUntil("picked in the queue", 5_000) { engine.loads.last().id == "t0" }

            escape()
            waitForIdle()
            onNodeWithTag("full-player").assertDoesNotExist()
            assertEquals(Screen.Home, navigator.current)
        }

    @Test
    fun aSmallWindowShowsOnePaneAtATime() =
        window(width = 900, height = 600) {
            onNodeWithTag("open-player").performClick()
            waitFor("full-player")
            onNodeWithTag("player-lyrics").assertExists()
            onNodeWithTag("player-queue").assertDoesNotExist()
            assertTrue("controls fit the smallest window", bounds("full-volume-slider").bottom <= 600f)
            assertTrue(bounds("full-cover").width >= 120f)
            screenshot("full-player-900")

            onNodeWithTag("player-tab-queue").performClick()
            waitFor("queue-list")
            assertEquals(PlayerPane.QUEUE, shell.playerPane)
            onNodeWithTag("player-close").performClick()
            waitForIdle()
            assertFalse(shell.playerOpen)
        }

    @Test
    fun namesLeadToTheirPagesAndBlurCanBeOff() =
        window(width = 1400, theme = ThemeSettings(DarkMode.ON, disableBlur = true)) {
            runOnIdle { shell.openPlayer() }
            waitFor("backdrop-colors")
            onNodeWithTag("backdrop-blur").assertDoesNotExist()
            screenshot("full-player-no-blur")

            onAllNodesWithTag("full-artist").onFirst().performClick()
            waitForIdle()
            assertEquals(Screen.Artist("UCexample", "The Examples"), navigator.current)
            assertFalse("the player makes way for the page", shell.playerOpen)

            runOnIdle { shell.openPlayer() }
            waitFor("full-album")
            onNodeWithTag("full-album").performClick()
            waitForIdle()
            assertEquals(Screen.Album("MPREexample", "Blue Hours"), navigator.current)
        }
}

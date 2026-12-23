/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.yumadesktop.AppContent
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.search.FakeSearchSource
import app.yumadesktop.search.SearchController
import app.yumadesktop.search.SearchHistory
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.theme.ThemeSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO

/** The app's own window buttons and drag areas, asked of a pretend window (opens nothing). */
@OptIn(ExperimentalTestApi::class)
class WindowFrameUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private class PretendFrame : WindowFrame {
        val asked = mutableListOf<String>()

        override fun minimize() {
            asked += "minimize"
        }

        override fun toggleMaximize() {
            asked += "maximize"
        }

        override fun close() {
            asked += "close"
        }

        override fun startMove() {
            asked += "move"
        }

        override fun startTopResize() {
            asked += "top"
        }
    }

    private val frame = PretendFrame()
    private val player = PlayerController(FakeStreams(), { FakeEngine() })
    private val settings by lazy { SettingsStore(File(temp.root, "s.preferences_pb")) }
    private val search by lazy { SearchController(FakeSearchSource(), SearchHistory(settings), suggestionDelayMillis = 0) }
    private val shell = ShellState()

    @After
    fun tearDown() {
        player.close()
        search.close()
        runBlocking { settings.close() }
    }

    private fun app(
        width: Int = 1200,
        screen: Screen = Screen.Home,
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = width, height = 750) {
        val navigator = Navigator().apply { navigate(screen) }
        setContent {
            CompositionLocalProvider(LocalWindowFrame provides frame) {
                WindowArea { AppContent(ThemeSettings(DarkMode.ON), navigator, search, player, shell) }
            }
        }
        block()
    }

    private fun ComposeUiTest.drag(tag: String) =
        onNodeWithTag(tag).performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(60f, 10f))
            release()
        }

    private fun ComposeUiTest.picture(name: String) {
        val file = File("build/screenshots").apply { mkdirs() }.resolve("$name.png")
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }

    @Test
    fun noButtonsWithoutAnOwnTitleBar() =
        runDesktopComposeUiTest(width = 1200, height = 750) {
            setContent { AppContent(ThemeSettings(), Navigator()) }
            onNodeWithTag("window-buttons").assertDoesNotExist()
        }

    @Test
    fun theButtonsAskTheWindow() =
        app {
            onNodeWithTag("window-minimize").performClick()
            onNodeWithTag("window-maximize").performClick()
            onNodeWithTag("window-close").performClick()
            assertEquals(listOf("minimize", "maximize", "close"), frame.asked)
        }

    @Test
    fun theTitleMovesAndDoubleClickEnlarges() =
        app {
            drag("screen-title")
            assertEquals(listOf("move"), frame.asked)

            frame.asked.clear()
            mainClock.advanceTimeBy(2_000)
            onNodeWithTag("screen-title").performMouseInput {
                click(center)
                advanceEventTime(80)
                click(center)
            }
            assertEquals(listOf("maximize"), frame.asked)
        }

    @Test
    fun otherButtonsDoNotMoveTheWindow() =
        app {
            drag("nav-home")
            drag("window-close")
            drag("now-playing-bar")
            assertTrue("asked ${frame.asked}", "move" !in frame.asked)
        }

    @Test
    fun theTopEdgeResizes() =
        app {
            onNodeWithTag("window-top-edge").performMouseInput {
                moveTo(center)
                press()
                release()
            }
            assertEquals(listOf("top"), frame.asked)
        }

    @Test
    fun theButtonsFitTheNarrowSidebar() =
        app(width = 900) {
            val buttons = onNodeWithTag("window-buttons").getBoundsInRoot()
            val sidebar = onNodeWithTag("sidebar-collapsed").getBoundsInRoot()
            assertTrue("$buttons in $sidebar", buttons.left >= sidebar.left && buttons.right <= sidebar.right)
            assertEquals(48f, (buttons.right - buttons.left).value, 1f)
            picture("window-frame-narrow")
        }

    @Test
    fun theFullPlayerHasThemToo() =
        app(screen = Screen.Search) {
            onNodeWithTag("search-box").performTextInput("Adele")
            onNodeWithTag("search-box").performKeyInput { pressKey(Key.Enter) }
            waitUntil("results", 10_000) { onAllNodesWithTag("result-row").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Adele songs 3").performClick()
            waitForIdle()
            onNodeWithTag("window-close").performMouseInput { moveTo(center) }
            waitForIdle()
            picture("window-frame")

            runOnUiThread { shell.openPlayer() }
            waitUntil("full player", 5_000) { onAllNodesWithTag("player-close").fetchSemanticsNodes().isNotEmpty() }
            // The pages stay, undrawn, under the player; the player's own buttons come last.
            onAllNodesWithTag("window-minimize").onLast().performClick()
            assertEquals(listOf("minimize"), frame.asked)
            picture("window-frame-player")
        }
}

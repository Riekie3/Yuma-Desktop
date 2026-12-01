/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.home

import androidx.compose.ui.graphics.toAwtImage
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
import app.yumadesktop.history.DatabaseHistoryStore
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.online.FakeOnlineApi
import app.yumadesktop.online.HomeController
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.QuickPicksDisplayMode
import app.yumadesktop.settings.QuickPicksDisplayModeKey
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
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

/** Task 7.4: the three ways Home shows the quick picks, with made-up YouTube Music pages (offline). */
@OptIn(ExperimentalTestApi::class)
class QuickPicksUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val navigator = Navigator()
    private val api = FakeOnlineApi()
    private val home by lazy { HomeController(api, saved.library) }
    private val heard = (0 until 6).map { "h$it" }

    @After
    fun tearDown() {
        home.close()
        player.close()
        saved.close()
    }

    private fun window(
        mode: QuickPicksDisplayMode?,
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = 1200, height = 900) {
        runBlocking {
            val store = DatabaseHistoryStore(saved.database)
            heard.forEach { store.add(savedTrack(it, "Heard $it"), 60_000) }
            if (mode != null) saved.settings.set(QuickPicksDisplayModeKey, mode.name)
        }
        setContent {
            AppContent(ThemeSettings(DarkMode.ON), navigator, player = player, library = saved.library, home = home, settings = saved.settings)
        }
        block()
    }

    private fun ComposeUiTest.waitFor(tag: String) = waitUntil(tag, 5_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        File("build/screenshots").mkdirs()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/screenshots/$name.png"))
    }

    /** The height in dp of the first quick pick: a row of the list is 60, a cover much more. */
    private fun ComposeUiTest.pickHeight(): Float {
        val node = onAllNodesWithTag("quick-pick").onFirst().fetchSemanticsNode()
        return node.size.height / density.density
    }

    private fun ComposeUiTest.has(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun theCarouselIsTheDefaultAndRollLandsOnAPickAndPlaysIt() =
        window(mode = null) {
            waitFor("quick-pick")
            waitFor("quick-picks-roll")
            assertTrue("a carousel has no Play all", !has("quick-picks-play"))
            assertTrue("big covers", pickHeight() > 250)
            shot("quick-picks-carousel")

            onNodeWithTag("quick-picks-roll").performClick()
            waitUntil("the pick", 20_000) { has("quick-picks-result") }
            waitUntil("playing", 5_000) { engine.loads.isNotEmpty() }
            assertTrue(engine.loads.last().id in heard)
            // It can be rolled again.
            onNodeWithTag("quick-picks-roll").assertExists()
        }

    @Test
    fun cardsPlayFromTheOneClickedAndHaveAPlayAllButton() =
        window(mode = QuickPicksDisplayMode.CARD) {
            waitFor("quick-pick")
            assertTrue(!has("quick-picks-roll"))
            assertTrue("a card is a cover", pickHeight() > 150)
            shot("quick-picks-cards")
            onAllNodesWithTag("quick-pick").onFirst().performClick()
            waitUntil("playing", 5_000) { engine.loads.isNotEmpty() }
            assertTrue(engine.loads.last().id in heard)

            val before = engine.loads.size
            onNodeWithTag("quick-picks-play").performClick()
            waitUntil("play all", 5_000) { engine.loads.size > before }
        }

    @Test
    fun theListKeepsTheSongsInRows() =
        window(mode = QuickPicksDisplayMode.LIST) {
            waitFor("quick-pick")
            assertTrue("a row of a list is low, a cover is not", pickHeight() < 100)
            assertTrue(!has("quick-picks-roll"))
            waitFor("quick-picks-play")
            shot("quick-picks-list")
        }

    @Test
    fun theModeIsChosenInAppearanceSettings() =
        window(mode = null) {
            waitFor("quick-picks-roll")
            navigator.navigate(Screen.Settings)
            waitFor("setting-quick-picks-mode-LIST")
            onNodeWithTag("setting-quick-picks-mode-LIST").performClick()
            waitUntil("saved", 5_000) { runBlocking { saved.settings.get(QuickPicksDisplayModeKey) } == QuickPicksDisplayMode.LIST.name }
            navigator.navigate(Screen.Home)
            waitFor("quick-pick")
            assertTrue(pickHeight() < 100)
            assertTrue(!has("quick-picks-roll"))
            assertEquals(QuickPicksDisplayMode.LIST.name, runBlocking { saved.settings.get(QuickPicksDisplayModeKey) })
        }
}

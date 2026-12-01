/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.home

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.history.DatabaseHistoryStore
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.online.FakeOnlineApi
import app.yumadesktop.online.HomeController
import app.yumadesktop.online.fakePlaylist
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO

/** The Home page with made-up YouTube Music pages (offline). */
@OptIn(ExperimentalTestApi::class)
class HomeScreenTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val navigator = Navigator()
    private val api = FakeOnlineApi()
    private val home by lazy { HomeController(api, saved.library) }

    @After
    fun tearDown() {
        home.close()
        player.close()
        saved.close()
    }

    private fun window(
        height: Int = 760,
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = 1200, height = height) {
        setContent {
            AppContent(ThemeSettings(DarkMode.ON), navigator, player = player, library = saved.library, home = home)
        }
        block()
    }

    private fun ComposeUiTest.waitFor(tag: String) =
        waitUntil(tag, 5_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.scrollTo(text: String) {
        onNodeWithTag("home-feed").performScrollToNode(hasText(text))
        waitForIdle()
    }

    @Test
    fun showsRowsPlaysSongsAndOpensPages() {
        api.playlists = listOf(fakePlaylist("mine", "My road songs"))
        runBlocking {
            val store = DatabaseHistoryStore(saved.database)
            repeat(6) { store.add(savedTrack("h$it", "Heard $it"), 60_000) }
        }
        window(height = 1400) {
            waitFor("quick-pick")
            waitFor("account-playlists")
            onNodeWithText("Quick picks").assertExists()
            scrollTo("Fresh songs")
            File("build/screenshots").mkdirs()
            onNodeWithTag("home-feed").performScrollToNode(hasText("Quick picks"))
            waitForIdle()
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/screenshots/home-fake.png"))

            // A row of songs plays from the one clicked.
            scrollTo("Fresh songs")
            onNode(hasTestTag("section-song") and hasText("Fresh 2")).performClick()
            waitUntil("playing", 5_000) { engine.loads.lastOrNull()?.id == "f2" }

            // Cards open their pages.
            scrollTo("Albums for you")
            onNode(hasTestTag("card") and hasText("Blue Hours")).performClick()
            waitForIdle()
            assertEquals(Screen.Album("MPREa1", "Blue Hours"), navigator.current)
        }
    }

    @Test
    fun filtersWithAChipAndLoadsMore() {
        window {
            waitFor("home-chips")
            // The short feed ends on screen, so the next part is asked for by itself.
            waitUntil("more", 5_000) { home.feed.value.continuation == null && home.feed.value.sections.size == 3 }
            onNodeWithTag("home-chips-0").performClick()
            waitUntil("filtered", 5_000) { home.feed.value.selected != null && !home.feed.value.loading }
            waitUntil("the filtered rows", 5_000) {
                onAllNodesWithText("Slow evening").fetchSemanticsNodes().isNotEmpty() &&
                    onAllNodesWithText("Fresh songs").fetchSemanticsNodes().isEmpty()
            }
        }
    }

    @Test
    fun offersRetryWhenOffline() {
        api.offline = true
        window {
            waitFor("home-failed")
            onNodeWithText("Could not load this page").assertExists()
            api.offline = false
            onNodeWithTag("home-retry").performClick()
            waitFor("shelf")
            onNodeWithTag("home-failed").assertDoesNotExist()
        }
    }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.online

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.online.FakeOnlineApi
import app.yumadesktop.online.OnlinePages
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.HideExplicitKey
import app.yumadesktop.ui.items.Online
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO

/** Album and artist pages with made-up YouTube Music pages (offline). */
@OptIn(ExperimentalTestApi::class)
class AlbumArtistUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val navigator = Navigator()
    private val api = FakeOnlineApi()
    private val pages = OnlinePages()

    @After
    fun tearDown() {
        pages.close()
        player.close()
        saved.close()
    }

    private fun window(
        first: Screen,
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = 1200, height = 900) {
        navigator.navigate(first)
        setContent {
            AppContent(
                ThemeSettings(DarkMode.ON),
                navigator,
                player = player,
                library = saved.library,
                online = Online(api, pages),
            )
        }
        block()
    }

    private fun ComposeUiTest.waitFor(tag: String) =
        waitUntil(tag, 5_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.screenshot(name: String) {
        File("build/screenshots").mkdirs()
        waitForIdle()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/screenshots/$name.png"))
    }

    private fun queued() = player.queue.state.value.entries.map { it.track.id }

    @Test
    fun anAlbumPlaysAllSavesAndHidesExplicitSongs() {
        runBlocking { saved.settings.set(HideExplicitKey, true) }
        window(Screen.Album("MPREblue", "Blue Hours")) {
            waitFor("album-song")
            screenshot("album-fake")
            assertEquals(6, onAllNodesWithTag("album-song").fetchSemanticsNodes().size)

            onNodeWithTag("album-play").performClick()
            waitUntil("playing", 5_000) { engine.loads.lastOrNull()?.id == "al0" }
            assertEquals(List(6) { "al$it" }, queued())

            onNode(hasTestTag("album-song") and hasText("Track 4")).performClick()
            waitUntil("fourth", 5_000) { engine.loads.lastOrNull()?.id == "al3" }

            onNodeWithTag("album-save").performClick()
            waitUntil("saved", 5_000) { runBlocking { saved.library.bookmarks.albumSaved("MPREblue").first() } }
            waitUntil("label", 5_000) { onAllNodes(hasText("In library")).fetchSemanticsNodes().isNotEmpty() }

            onNodeWithTag("album-artist").performClick()
            waitFor("artist-name")
            assertEquals(Screen.Artist("UCArtist", "Artist"), navigator.current)
            // Back shows the album at once, without asking again.
            onNodeWithTag("nav-back").performClick()
            waitFor("album-song")
            assertEquals(1, api.calls.count { it == "album MPREblue" })
        }
    }

    @Test
    fun anArtistPlaysSubscribesAndShowsEverything() {
        window(Screen.Artist("UCband", "The Examples")) {
            waitFor("artist-song")
            screenshot("artist-fake")
            assertEquals(5, onAllNodesWithTag("artist-song").fetchSemanticsNodes().size)

            // No play endpoint: Play uses the top songs.
            onNodeWithTag("artist-play").performClick()
            waitUntil("top songs", 5_000) { engine.loads.lastOrNull()?.id == "top0" }
            assertEquals(7, queued().size)

            onNodeWithTag("artist-radio").performClick()
            waitUntil("radio", 5_000) { engine.loads.lastOrNull()?.id == "q-radio-list-0" }

            onNodeWithTag("artist-subscribe").performClick()
            waitUntil("subscribed", 5_000) { runBlocking { saved.library.bookmarks.artistSaved("UCband").first() } }

            onNodeWithTag("see-all").performClick()
            waitFor("items-song")
            assertEquals(Screen.ArtistItems("VLall-songs", null, "Top songs"), navigator.current)
            // The list ends on screen, so the next part is asked for.
            waitUntil("more", 5_000) { api.calls.contains("items more songs-2") }
            onNodeWithTag("items-list").performScrollToNode(hasText("More 5"))
            onNodeWithText("More 5").assertExists()

            onNodeWithTag("nav-back").performClick()
            waitFor("artist-page")
            onNodeWithTag("artist-page").performScrollToNode(hasText("Second Wind"))
            onNode(hasTestTag("card") and hasText("Second Wind")).performClick()
            waitFor("album-page")
            assertEquals(Screen.Album("MPREtwo", "Second Wind"), navigator.current)
        }
    }

    @Test
    fun aPageThatFailsCanBeTriedAgain() {
        api.offline = true
        window(Screen.Album("MPREblue", "Blue Hours")) {
            waitFor("page-failed")
            api.offline = false
            onNodeWithTag("page-retry").performClick()
            waitFor("album-song")
        }
    }
}

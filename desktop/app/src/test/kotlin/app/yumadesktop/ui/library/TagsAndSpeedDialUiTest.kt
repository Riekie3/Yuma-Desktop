/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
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

/** Tagging playlists and pinning to speed dial in the window (offline). */
@OptIn(ExperimentalTestApi::class)
class TagsAndSpeedDialUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val navigator = Navigator()

    @After
    fun tearDown() {
        player.close()
        saved.close()
    }

    private fun window(block: ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = 1100, height = 760) {
            setContent { AppContent(ThemeSettings(), navigator, player = player, library = saved.library) }
            block()
        }

    private fun ComposeUiTest.waitForCount(
        tag: String,
        count: Int,
    ) = waitUntil("$count x $tag", 5_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().size == count }

    private fun playlistId(name: String) =
        runBlocking { saved.library.playlists.all().first().first { it.title == name }.id }

    @Test
    fun tagsAPlaylistAndFiltersByIt() {
        runBlocking {
            saved.library.playlists.create("Quiet", listOf(savedTrack("a"))).join()
            saved.library.playlists.create("Loud", listOf(savedTrack("b"))).join()
        }
        window {
            runOnIdle { navigator.navigate(Screen.Playlist(playlistId("Quiet"), "Quiet")) }
            waitForCount("playlist-tags", 1)
            onNodeWithTag("playlist-tags").performClick()
            onNodeWithTag("tag-name").performTextReplacement("Chill")
            onAllNodesWithTag("tag-color")[1].performClick()
            onNodeWithTag("tag-save").performClick()
            waitForCount("tag-row", 1)
            onNodeWithTag("dialog-cancel").performClick()
            waitForCount("playlist-tag", 1)

            onNodeWithTag("nav-library").performClick()
            onNodeWithTag("library-tab-playlists").performClick()
            waitForCount("playlist-row", 2)
            onNodeWithTag("tag-filter").performClick()
            waitForCount("playlist-row", 1)
            onNode(hasTestTag("playlist-row") and hasText("Quiet")).assertExists()
            onNodeWithTag("tag-filter").performClick()
            waitForCount("playlist-row", 2)
        }
    }

    @Test
    fun pinsASongAndAPlaylistAndPlaysFromSpeedDial() {
        runBlocking {
            saved.library.likes.toggle(savedTrack("a", "First")).join()
            saved.library.playlists.create("Mix", listOf(savedTrack("b"))).join()
        }
        window {
            // Pin a song from its right-click menu.
            onNodeWithTag("nav-library").performClick()
            waitForCount("library-song", 1)
            onNodeWithTag("library-song").performMouseInput { rightClick() }
            onNodeWithText("Pin to speed dial").performClick()
            waitUntil("pinned", 5_000) { runBlocking { saved.library.speedDial.pins.first().size == 1 } }

            // Pin a playlist from its page; the sidebar lists it.
            runOnIdle { navigator.navigate(Screen.Playlist(playlistId("Mix"), "Mix")) }
            waitForCount("playlist-pin", 1)
            onNodeWithTag("playlist-pin").performClick()
            waitForCount("nav-playlist-${playlistId("Mix")}", 1)

            onNodeWithTag("nav-home").performClick()
            waitForCount("speed-dial-tile", 2)
            onNode(hasTestTag("speed-dial-tile") and hasText("First")).performClick()
            waitUntil("playing", 5_000) { engine.loads.lastOrNull()?.id == "a" }

            onNode(hasTestTag("speed-dial-tile") and hasText("Mix")).performClick()
            waitForCount("playlist-song", 1)

            // Unpin from speed dial.
            onNodeWithTag("nav-home").performClick()
            waitForCount("speed-dial-tile", 2)
            onAllNodesWithTag("speed-dial-tile").onFirst().performMouseInput { rightClick() }
            onNodeWithText("Remove from speed dial").performClick()
            waitForCount("speed-dial-tile", 1)
            assertEquals(1, runBlocking { saved.library.speedDial.pins.first().size })
        }
    }
}

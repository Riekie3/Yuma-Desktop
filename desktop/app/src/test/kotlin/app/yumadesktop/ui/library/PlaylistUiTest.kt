/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.history.DatabaseHistoryStore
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

/** Making and editing playlists in the window, with a real database and a fake player (offline). */
@OptIn(ExperimentalTestApi::class)
class PlaylistUiTest {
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
        runDesktopComposeUiTest(width = 1100, height = 700) {
            setContent { AppContent(ThemeSettings(), navigator, player = player, library = saved.library) }
            block()
        }

    private fun playlists() = runBlocking { saved.library.playlists.all().first() }

    private fun songsOf(id: String) = runBlocking { saved.library.playlists.songs(id).first().map { it.song.song.id } }

    private fun ComposeUiTest.waitForRows(
        tag: String,
        count: Int,
    ) = waitUntil("$count x $tag", 5_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().size == count }

    @Test
    fun createsFromTheLibraryAndAddsFromASongsMenu() {
        runBlocking { DatabaseHistoryStore(saved.database).add(savedTrack("a", "First"), 40_000) }
        window {
            onNodeWithTag("nav-library").performClick()
            onNodeWithTag("library-tab-playlists").performClick()
            waitForRows("playlist-create", 1)
            onNodeWithTag("playlist-create").performClick()
            onNodeWithTag("name-field").performTextReplacement("Road trip")
            onNodeWithTag("dialog-confirm").performClick()
            waitForRows("playlist-row", 1)

            onNodeWithTag("nav-history").performClick()
            waitForRows("history-play", 1)
            onAllNodesWithTag("history-play").onFirst().performMouseInput { rightClick() }
            onNodeWithText("Add to playlist").performClick()
            waitForRows("add-to-playlist-row", 1)
            onAllNodesWithTag("add-to-playlist-row").onFirst().performClick()
            waitUntil("added", 5_000) { songsOf(playlists().single().id) == listOf("a") }
        }
    }

    @Test
    fun opensPlaysReordersRemovesRenamesAndDeletes() {
        runBlocking { saved.library.playlists.create("Mix", listOf("a", "b", "c").map { savedTrack(it) }).join() }
        val id = playlists().single().id
        window {
            runOnIdle { navigator.navigate(Screen.Playlist(id, "Mix")) }
            waitForRows("playlist-song", 3)

            onNodeWithTag("playlist-play").performClick()
            waitUntil("playing", 5_000) { engine.loads.isNotEmpty() }
            assertEquals(listOf("a", "b", "c"), player.queue.state.value.entries.map { it.track.id })

            // Drag the last song to the top, as a hand does.
            val rows = onAllNodesWithTag("playlist-song").fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.top }
            val start = Offset(rows[2].left + 20f, rows[2].center.y)
            val distance = rows[0].center.y - rows[2].center.y
            onRoot().performMouseInput {
                moveTo(start)
                press()
            }
            repeat(16) {
                onRoot().performMouseInput { moveBy(Offset(0f, distance / 16), delayMillis = 20) }
                waitForIdle()
            }
            onRoot().performMouseInput { release() }
            waitUntil("reordered", 5_000) { songsOf(id) == listOf("c", "a", "b") }

            onNode(hasTestTag("playlist-song") and hasText("Song a")).performMouseInput { rightClick() }
            onNodeWithText("Remove from playlist").performClick()
            waitForRows("playlist-song", 2)
            assertEquals(listOf("c", "b"), songsOf(id))

            onNodeWithTag("playlist-rename").performClick()
            onNodeWithTag("name-field").performTextReplacement("Evening")
            onNodeWithTag("dialog-confirm").performClick()
            waitUntil("renamed", 5_000) { playlists().single().playlist.name == "Evening" }
            waitUntil("title", 5_000) {
                onAllNodesWithTag("screen-title").fetchSemanticsNodes().any { it.config.toString().contains("Evening") }
            }
            onNodeWithTag("screen-title").assertTextContains("Evening")

            onNodeWithTag("playlist-delete").performClick()
            onNodeWithTag("dialog-confirm").performClick()
            waitUntil("deleted", 5_000) { playlists().isEmpty() }
            runOnIdle { assertEquals(Screen.Home, navigator.current) }
        }
    }
}

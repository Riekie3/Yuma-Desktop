/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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

/** The History page and the hearts, with a real database and a fake player (runs offline). */
@OptIn(ExperimentalTestApi::class)
class HistoryUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })

    @After
    fun tearDown() {
        player.close()
        saved.close()
    }

    @Test
    fun listsPlaysPlaysThemLikesThemAndClears() {
        runBlocking {
            val store = DatabaseHistoryStore(saved.database)
            store.add(savedTrack("a", "First"), 40_000)
            store.add(savedTrack("b", "Second"), 40_000)
        }
        runDesktopComposeUiTest(width = 1100, height = 700) {
            val navigator = Navigator()
            setContent { AppContent(ThemeSettings(), navigator, player = player, library = saved.library) }
            onNodeWithTag("nav-history").performClick()
            waitUntil("two plays", 5_000) { onAllNodesWithTag("history-play").fetchSemanticsNodes().size == 2 }
            assertEquals(1, onAllNodesWithTag("history-day").fetchSemanticsNodes().size)

            // The newest is first: clicking it queues both songs and plays "Second".
            onAllNodesWithTag("history-play").onFirst().performClick()
            waitUntil("playing", 5_000) { engine.loads.isNotEmpty() }
            assertEquals("b", engine.loads.last().id)
            assertEquals(listOf("b", "a"), player.queue.state.value.entries.map { it.track.id })

            // The heart in the bar belongs to the playing song.
            waitUntil("heart", 5_000) { onAllNodesWithTag("like").fetchSemanticsNodes().isNotEmpty() }
            val barHeart = onAllNodesWithTag("like").fetchSemanticsNodes().size - 1
            onAllNodesWithTag("like")[barHeart].performClick()
            waitUntil("liked", 5_000) { runBlocking { saved.database.likedSongIds().first() } == listOf("b") }
            waitForIdle()
            onAllNodesWithTag("like")[barHeart].assertContentDescriptionEquals("Remove like")

            onNodeWithTag("history-clear-all").performClick()
            onNodeWithTag("dialog-confirm").performClick()
            waitUntil("empty", 5_000) { onAllNodesWithTag("empty-list").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(listOf("b"), runBlocking { saved.database.likedSongIds().first() })
        }
    }
}

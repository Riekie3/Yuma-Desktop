/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.settings.SongSortDescendingKey
import app.yumadesktop.settings.SongSortTypeKey
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.theme.ThemeSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The library page in the window, with a real database and a fake player (offline). */
@OptIn(ExperimentalTestApi::class)
class LibraryUiTest {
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

    private fun ComposeUiTest.titles(tag: String): List<String?> =
        onAllNodesWithTag(tag)
            .fetchSemanticsNodes()
            .sortedBy { it.boundsInRoot.top }
            .map { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }

    private fun ComposeUiTest.waitForOrder(
        tag: String,
        vararg expected: String,
    ) = waitUntil("$tag in order ${expected.toList()}", 5_000) { titles(tag) == expected.toList() }

    @Test
    fun showsLikedSongsAndPlaylistsAndSortingChangesTheOrder() {
        runBlocking {
            val songs =
                listOf(
                    savedTrack("b", "Banana", artist = "Zed", albumId = "MPRE1"),
                    savedTrack("a", "Apple", artist = "Amy", albumId = "MPRE2"),
                    savedTrack("c", "Cherry", artist = "Zed", albumId = "MPRE1"),
                )
            for (song in songs) {
                saved.library.likes.toggle(song).join()
                Thread.sleep(3)
            }
            saved.library.playlists.create("Mix", songs).join()
        }
        window {
            onNodeWithTag("nav-library").performClick()
            // Newest first to begin with.
            waitForOrder("library-song", "Cherry", "Apple", "Banana")

            onNodeWithTag("sort-by").performClick()
            onNodeWithTag("sort-NAME").performClick()
            waitForOrder("library-song", "Cherry", "Banana", "Apple")
            onNodeWithTag("sort-direction").performClick()
            waitForOrder("library-song", "Apple", "Banana", "Cherry")
            runBlocking {
                val settings = saved.settings.data.first()
                assertEquals("NAME", settings[SongSortTypeKey])
                assertEquals(false, settings[SongSortDescendingKey])
            }

            // A click plays the list as shown, from that song.
            onAllNodesWithTag("library-song").onFirst().performClick()
            waitUntil("playing", 5_000) { engine.loads.isNotEmpty() }
            assertEquals(listOf("a", "b", "c"), player.queue.state.value.entries.map { it.track.id })

            onNodeWithTag("library-tab-playlists").performClick()
            waitForOrder("playlist-row", "Mix")

            onNodeWithTag("library-tab-artists").performClick()
            waitUntil("artists", 5_000) { titles("artist-row").size == 2 }

            onNodeWithTag("library-tab-albums").performClick()
            waitUntil("albums", 5_000) { titles("album-row").size == 2 }
            onNodeWithTag("sort-by").performClick()
            onNodeWithTag("sort-NAME").performClick()
            onNodeWithTag("sort-direction").performClick()
            waitForOrder("album-row", "Album MPRE1", "Album MPRE2")

            onAllNodesWithTag("album-row").onFirst().performClick()
            waitUntil("album page", 5_000) { titles("library-song").size == 2 }
            assertEquals(listOf("Banana", "Cherry"), titles("library-song"))
        }
    }

    @Test
    fun anEmptyLibrarySaysSo() =
        window {
            onNodeWithTag("nav-library").performClick()
            waitUntil("empty", 5_000) { onAllNodesWithTag("empty-list").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("song-filter-library").performClick()
            waitUntil("empty", 5_000) { onAllNodesWithTag("empty-list").fetchSemanticsNodes().isNotEmpty() }
        }
}

package app.yumadesktop.ui.shell

import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.library.Library
import app.yumadesktop.library.savedTrack
import app.yumadesktop.notice.Notices
import app.yumadesktop.player.DislikeSkipper
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.DislikedSongIdsKey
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

/** The thumb down of the player bar: the song is left, and "Undo" takes the dislike back. */
@OptIn(ExperimentalTestApi::class)
class DislikeUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val settings by lazy { SettingsStore(File(temp.root, "s.preferences_pb")) }
    private val database by lazy { MusicDatabase.open(File(temp.root, "db")) }
    private val notices = Notices()
    private val library by lazy { Library(database, settings, notices) }
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val skipper by lazy { DislikeSkipper(player, library.dislikes.ids) }

    @After
    fun tearDown() {
        skipper.close()
        player.close()
        library.close()
        database.close()
        runBlocking { settings.close() }
    }

    private fun ComposeUiTest.has(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private val playing: String? get() = player.queue.state.value.current?.track?.id

    @Test
    fun theLibraryListsDislikedSongsAndBringsOneBack() {
        runBlocking { settings.set(DislikedSongIdsKey, setOf("old-one")) }
        runDesktopComposeUiTest(width = 1200, height = 800) {
            val navigator = Navigator()
            setContent {
                AppContent(ThemeSettings(DarkMode.ON), navigator, player = player, settings = settings, library = library)
            }
            library.dislikes.toggle(savedTrack("a", "Morning Light", "Aster"))
            waitUntil("saved", 10_000) { library.dislikes.ids.value.size == 2 }

            onNodeWithTag("nav-library").performClick()
            waitUntil("tabs", 10_000) { has("library-tab-playlists") }
            onNodeWithTag("library-tab-playlists").performClick()
            waitUntil("the entry", 10_000) { has("auto-disliked") }
            onNodeWithTag("auto-disliked").performClick()
            waitUntil("both songs", 10_000) { onAllNodesWithTag("disliked-song").fetchSemanticsNodes().size == 2 }
            waitForIdle()
            File("build/screenshots").mkdirs()
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/screenshots/disliked-list.png"))

            // By title, so the named song is first and the one known only by its id is last.
            onAllNodesWithTag("remove-dislike")[0].performClick()
            waitUntil("one left", 10_000) { library.dislikes.ids.value == setOf("old-one") }
            waitUntil("one row", 10_000) { onAllNodesWithTag("disliked-song").fetchSemanticsNodes().size == 1 }
            onAllNodesWithTag("remove-dislike")[0].performClick()
            waitUntil("empty", 10_000) { has("empty-list") }
        }
    }

    @Test
    fun theThumbDownLeavesTheSongAndUndoTakesTheDislikeBack() =
        runDesktopComposeUiTest(width = 1200, height = 800) {
            skipper
            setContent {
                val shell = remember { ShellState().apply { queueOpen = true } }
                AppContent(
                    ThemeSettings(DarkMode.ON),
                    player = player,
                    shell = shell,
                    settings = settings,
                    notices = notices,
                    library = library,
                )
            }
            player.play(
                listOf(
                    savedTrack("a", "Morning Light", "Aster"),
                    savedTrack("b", "Paper Boats", "Linden"),
                    savedTrack("c", "Slow River", "Maren"),
                ),
                0,
            )
            waitUntil("bar", 10_000) { has("dislike") }

            onNodeWithTag("dislike").performClick()
            waitUntil("moved on", 10_000) { playing == "b" }
            waitUntil("the message", 10_000) { has("notice-undo") }
            waitForIdle()
            File("build/screenshots").mkdirs()
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/screenshots/dislike.png"))
            assertEquals(setOf("a"), library.dislikes.ids.value)

            onNodeWithTag("notice-undo").performClick()
            waitUntil("taken back", 10_000) { library.dislikes.ids.value.isEmpty() }
            assertTrue("undo does not move the playing song", playing == "b")
        }
}

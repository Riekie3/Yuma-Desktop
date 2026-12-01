/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.input.key.Key
import app.yumadesktop.AppContent
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.RepeatMode
import app.yumadesktop.search.FakeSearchSource
import app.yumadesktop.search.SearchController
import app.yumadesktop.search.SearchHistory
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.stream.StreamResolveException
import app.yumadesktop.ui.theme.ThemeSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The now-playing bar and search clicks, with a fake player and made-up results (runs offline). */
@OptIn(ExperimentalTestApi::class)
class PlayerUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val engine = FakeEngine()
    private val streams = FakeStreams()
    private val player = PlayerController(streams, { engine })
    private val settings by lazy { SettingsStore(File(temp.root, "s.preferences_pb")) }
    private val search by lazy { SearchController(FakeSearchSource(), SearchHistory(settings), suggestionDelayMillis = 0) }

    @After
    fun tearDown() {
        player.close()
        search.close()
        runBlocking { settings.close() }
    }

    private fun searchAndOpen(block: ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = 900, height = 650) {
            val navigator = Navigator().apply { navigate(Screen.Search) }
            setContent { AppContent(ThemeSettings(), navigator, search, player) }
            onNodeWithTag("search-box").performTextInput("Adele")
            onNodeWithTag("search-box").performKeyInput { pressKey(Key.Enter) }
            waitUntil("results", 10_000) { onAllNodesWithTag("result-row").fetchSemanticsNodes().isNotEmpty() }
            block()
        }

    private fun ComposeUiTest.waitForTitle(title: String) =
        waitUntil("title $title", 5_000) {
            onAllNodesWithTag("playing-title").fetchSemanticsNodes().any { node ->
                node.config.toString().contains(title)
            }
        }

    private fun ComposeUiTest.waitForDescription(
        tag: String,
        description: String,
    ) = waitUntil("$tag says $description", 5_000) {
        onAllNodes(hasTestTag(tag) and hasContentDescription(description), useUnmergedTree = false)
            .fetchSemanticsNodes()
            .isNotEmpty()
    }

    @Test
    fun nothingPlayingAtFirst() =
        runDesktopComposeUiTest(width = 900, height = 650) {
            setContent { AppContent(ThemeSettings(), Navigator(), search, player) }
            onNodeWithText("Nothing playing").assertExists()
            onNodeWithTag("previous").assertIsNotEnabled()
            onNodeWithTag("next").assertIsNotEnabled()
            onNodeWithTag("play-pause").assertIsNotEnabled()
        }

    /** Done check of task 2.4 (offline part): search, click a song, the bar shows it playing. */
    @Test
    fun clickingASearchResultPlaysIt() =
        searchAndOpen {
            onNodeWithText("Adele songs 3").performClick()
            waitUntil("loaded", 5_000) { engine.loads.isNotEmpty() }
            assertEquals("Adele-SONGS-3", engine.loads.single().id)
            waitForTitle("Adele songs 3")
            onNodeWithTag("playing-artist").assertTextEquals("Test artist")
            onNodeWithTag("duration", useUnmergedTree = true).assertTextEquals("3:20")
            waitForDescription("play-pause", "Pause")
            // The rest of the list is queued behind it.
            assertEquals(search.state.value.current.page!!.items.size, player.queue.state.value.entries.size)

            engine.positionMs.value = 65_400
            waitUntil("time shown", 5_000) {
                onAllNodesWithTag("position").fetchSemanticsNodes().any { it.config.toString().contains("1:05") }
            }

            onNodeWithTag("play-pause").performClick()
            waitForDescription("play-pause", "Play")
            onNodeWithTag("play-pause").performClick()
            waitForDescription("play-pause", "Pause")

            onNodeWithTag("next").performClick()
            waitForTitle("Adele songs 4")
            onNodeWithTag("previous").performClick()
            waitForTitle("Adele songs 3")
        }

    @Test
    fun shuffleRepeatVolumeAndSeek() =
        searchAndOpen {
            onNodeWithText("Adele songs 1").performClick()
            waitForTitle("Adele songs 1")

            onNodeWithTag("shuffle").performClick()
            waitForDescription("shuffle", "Shuffle is on")
            assertTrue(player.queue.state.value.shuffled)

            onNodeWithTag("repeat").performClick()
            waitForDescription("repeat", "Repeat queue")
            onNodeWithTag("repeat").performClick()
            waitForDescription("repeat", "Repeat current song")
            assertEquals(RepeatMode.ONE, player.queue.state.value.repeat)

            onNodeWithTag("mute").performClick()
            waitUntil(timeoutMillis = 10_000) { player.volume.value == 0f }
            onNodeWithContentDescription("Unmute").performClick()
            waitUntil(timeoutMillis = 10_000) { player.volume.value == 1f }
            onNodeWithTag("volume-slider").performMouseInput { click(Offset(width * 0.25f, height / 2f)) }
            waitUntil("volume from the slider", 10_000) { player.volume.value in 0.15f..0.35f }

            // Clicking half way along the seek bar jumps to the middle of the 3:20 song.
            onNodeWithTag("seek-slider").assertIsEnabled().performMouseInput { click(center) }
            waitUntil("seek", 10_000) { engine.seeks.isNotEmpty() }
            assertTrue("seeked to ${engine.seeks}", engine.seeks.last() in 90_000L..110_000L)
        }

    @Test
    fun aSongThatCannotPlayShowsTheReason() =
        searchAndOpen {
            // This song and the ones after it: it skips a few times, then says why.
            (2..9).forEach { streams.failures["Adele-SONGS-$it"] = StreamResolveException.Reason.NETWORK }
            onNodeWithText("Adele songs 2").performClick()
            waitUntil("error", 5_000) { onAllNodesWithTag("playback-error").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("playback-error")
                .assertTextEquals("Could not reach YouTube. Check your internet connection.")
            onNodeWithTag("play-pause").assertContentDescriptionEquals("Play")
        }
}

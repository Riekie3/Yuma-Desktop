/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.lyrics

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.lyrics.LyricsController
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.KaraokeStripKey
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.ShellState
import app.yumadesktop.ui.shell.handleShortcut
import app.yumadesktop.ui.theme.ThemeSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO

/** Task 10.1: the two-line lyrics strip above the song's name in the full player. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class KaraokeStripUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val navigator = Navigator()
    private val shell = ShellState()
    private val lyrics by lazy {
        LyricsController(
            saved.database,
            { _, _ -> "[00:01.00]First words of the song\n[00:06.00]Second line follows\n[00:11.00]And a third one" },
            settings = saved.settings,
        )
    }

    @After
    fun tearDown() {
        lyrics.close()
        player.close()
        saved.close()
    }

    private fun window(
        width: Int,
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = width, height = 860) {
        setContent {
            AppContent(ThemeSettings(DarkMode.OFF), navigator, player = player, shell = shell, library = saved.library, lyrics = lyrics)
        }
        player.play(listOf(Track(id = "song", title = "A Long Song", artists = "The Examples", durationSeconds = 205)), 0)
        waitUntil("playing", 10_000) { engine.loads.isNotEmpty() }
        runOnIdle {
            val event = KeyEvent(key = Key.L, type = KeyEventType.KeyDown, isCtrlPressed = true)
            assertTrue(handleShortcut(event, navigator, player = player, shell = shell))
        }
        waitFor("full-player")
        block()
    }

    private fun ComposeUiTest.waitFor(tag: String) =
        waitUntil(tag, 10_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.waitGone(tag: String) =
        waitUntil("no $tag", 10_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty() }

    private fun ComposeUiTest.at(ms: Long) {
        engine.positionMs.value = ms
        waitUntil("position $ms", 10_000) { player.positionMs.value == ms }
        waitForIdle()
    }

    @Test
    fun theStripShowsWhereTheLyricsPanelIsNotAndFollowsTheSong() =
        window(width = 900) {
            // The lyrics pane is open: the strip would say the same twice.
            at(7_000)
            waitFor("lyrics-list")
            waitGone("karaoke-strip")

            onNodeWithTag("player-tab-queue").performClick()
            waitFor("karaoke-strip")
            onNodeWithTag("karaoke-current").assertTextContains("Second line follows")
            onNodeWithTag("karaoke-next").assertTextContains("And a third one")
            File("build/screenshots").mkdirs()
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/screenshots/karaoke-strip-900.png"))

            at(12_000)
            waitUntil("moved on", 10_000) {
                runCatching { onNodeWithTag("karaoke-current").assertTextContains("And a third one") }.isSuccess
            }
        }

    @Test
    fun theSwitchInSettingsTurnsItOff() =
        window(width = 900) {
            at(2_000)
            onNodeWithTag("player-tab-queue").performClick()
            waitFor("karaoke-strip")
            runBlocking { saved.settings.set(KaraokeStripKey, false) }
            waitGone("karaoke-strip")
        }

    @Test
    fun aWideWindowHasTheLyricsBesideTheCoverSoNoStrip() =
        window(width = 1500) {
            at(2_000)
            waitFor("lyrics-list")
            waitGone("karaoke-strip")
        }
}

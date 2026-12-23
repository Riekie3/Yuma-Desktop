/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.download

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.download.DownloadFixture
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.online.FakeOnlineApi
import app.yumadesktop.online.OnlinePages
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.ui.items.Online
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Done check of task 9.5: the download buttons, menu lines and marks. */
@OptIn(ExperimentalTestApi::class)
class DownloadButtonsUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val fixture by lazy { DownloadFixture(temp.root, saved) }
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val navigator = Navigator()
    private val pages = OnlinePages()
    private val api = FakeOnlineApi()

    @After
    fun tearDown() {
        fixture.close()
        pages.close()
        player.close()
        saved.close()
    }

    private fun window(
        first: Screen,
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = 1200, height = 900) {
        player.play(listOf(savedTrack("nowplaying", "Playing now")), 0)
        waitUntil("playing", 5_000) { engine.loads.isNotEmpty() }
        navigator.navigate(first)
        fixture.engine.start()
        setContent {
            AppContent(
                // Flat panels: these tests are about downloading, and glass is slow to draw without a graphics chip.
                ThemeSettings(DarkMode.ON, disableBlur = true),
                navigator,
                player = player,
                library = saved.library,
                online = Online(api, pages),
                downloads = fixture.downloads,
            )
        }
        block()
    }

    private fun ComposeUiTest.count(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun ComposeUiTest.waitForCount(
        tag: String,
        expected: Int,
        // Generous: tests draw without a graphics chip, where each frame of the window takes a while.
    ) = waitUntil("$expected of $tag", 90_000) { count(tag) == expected }

    private fun ComposeUiTest.menuOf(tag: String) {
        waitUntil(tag, 5_000) { count(tag) > 0 }
        onAllNodesWithTag(tag).onFirst().performMouseInput { rightClick() }
        waitForIdle()
    }

    private fun ComposeUiTest.choose(label: String) {
        waitUntil("menu offers $label", 5_000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(label).performClick()
        waitForIdle()
    }

    private fun album() = Screen.Album("MPREa1", "Blue Hours")

    @Test
    fun aSongIsDownloadedAndRemovedFromItsMenu() =
        window(album()) {
            menuOf("album-song")
            choose("Download")
            waitForCount("download-done", 1)

            menuOf("album-song")
            choose("Remove download")
            waitForCount("download-done", 0)
            waitUntil("file gone", 5_000) { fixture.store.fileOf("al0") == null }
        }

    @Test
    fun anAlbumShowsDoneRunningAndWaitingSongsThenIsRemoved() =
        window(album()) {
            // al0 and al1 finish; al2 and al3 stop half way; the rest wait their turn.
            fixture.hold("al2", "al3", "al4", "al5", "rude")
            waitUntil("button", 5_000) { count("download-all") == 1 }
            onNodeWithTag("download-all").performClick()

            waitForCount("download-done", 2)
            waitForCount("download-running", 2)
            waitUntil("waiting songs", 10_000) { count("download-waiting") >= 2 }
            // The notice has a moment to go, then the picture for the task's done check.
            mainClock.advanceTimeBy(6_000)
            val picture = File("build/reports/screens").apply { mkdirs() }.resolve("downloads-album.png")
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", picture)

            fixture.release("al2", "al3", "al4", "al5", "rude")
            waitForCount("download-done", 7)
            waitForCount("download-all", 0)

            onNodeWithTag("remove-downloads").performClick()
            waitUntil("asked first", 5_000) { onAllNodesWithText("Delete").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Delete").performClick()
            waitForCount("download-done", 0)
            waitUntil("button back", 5_000) { count("download-all") == 1 }
        }

    @Test
    fun theButtonInThePlayerFollowsTheSong() =
        window(album()) {
            fixture.hold("nowplaying")
            waitUntil("button", 5_000) { count("download-button") > 0 }
            onAllNodesWithTag("download-button").onFirst().performClick()
            waitUntil("running", 10_000) { count("download-running") > 0 }

            fixture.release("nowplaying")
            waitUntil("done", 10_000) { count("download-done") > 0 }
            runBlocking { check(fixture.store.isDownloaded("nowplaying")) }

            onAllNodesWithTag("download-button").onFirst().performClick()
            waitForCount("download-done", 0)
        }

    @Test
    fun aSongThatCannotBeDownloadedSaysSoAndCanBeRetried() =
        window(album()) {
            fixture.unavailable += "al0"
            menuOf("album-song")
            choose("Download")
            waitForCount("download-failed", 1)

            fixture.unavailable -= "al0"
            menuOf("album-song")
            choose("Retry")
            waitForCount("download-done", 1)
        }
}

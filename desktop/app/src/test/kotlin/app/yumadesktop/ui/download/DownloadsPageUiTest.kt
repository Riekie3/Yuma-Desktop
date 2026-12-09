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
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.download.DownloadFixture
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.LibraryTabKey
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

/** Done check of task 9.6: the Downloaded tab, its queue controls, and a restart. */
@OptIn(ExperimentalTestApi::class)
class DownloadsPageUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private var saved: TestLibrary? = null
    private var fixture: DownloadFixture? = null
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })

    private val album = listOf("Alpha", "Bravo", "Charlie", "Delta", "Echo").map { savedTrack("song$it", it) }
    private val held = arrayOf("songCharlie", "songDelta", "songEcho")

    /** Everything the app opens at start, from the files in the temporary folder. */
    private fun start(): DownloadFixture {
        val library = TestLibrary(temp.root).also { saved = it }
        runBlocking { library.settings.set(LibraryTabKey, "DOWNLOADED") }
        return DownloadFixture(temp.root, library).also {
            fixture = it
            runBlocking { it.store.tidyUp() }
        }
    }

    private fun quit() {
        fixture?.close()
        saved?.close()
        fixture = null
        saved = null
    }

    @After
    fun tearDown() {
        quit()
        player.close()
    }

    private fun window(
        app: DownloadFixture,
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = 1200, height = 900) {
        val navigator = Navigator().apply { navigate(Screen.Library) }
        setContent {
            AppContent(
                ThemeSettings(DarkMode.ON),
                navigator,
                player = player,
                library = saved!!.library,
                downloads = app.downloads,
            )
        }
        block()
    }

    private fun ComposeUiTest.count(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun ComposeUiTest.waitForCount(
        tag: String,
        expected: Int,
    ) = waitUntil("$expected of $tag", 10_000) { count(tag) == expected }

    private fun ComposeUiTest.click(tag: String) {
        waitUntil(tag, 10_000) { count(tag) > 0 }
        onAllNodesWithTag(tag).onFirst().performClick()
        waitForIdle()
    }

    @Test
    fun theListAndTheUnfinishedSongsAreStillThereAfterARestart() {
        val first = start()
        first.hold(*held)
        first.engine.start()
        window(first) {
            first.downloads.download(album)
            waitForCount("downloaded-song", 2)
            waitForCount("queued-song", 3)
        }
        quit()

        val second = start()
        second.hold(*held)
        second.engine.start()
        window(second) {
            waitForCount("downloaded-song", 2)
            waitForCount("queued-song", 3)
            waitForCount("download-running", 2)
            waitUntil("progress in words", 10_000) {
                onAllNodesWithText("Downloading, 50%", substring = true).fetchSemanticsNodes().size == 2
            }
            assertEquals(0, onAllNodesWithText("%%", substring = true).fetchSemanticsNodes().size)
            ImageIO.write(
                onRoot().captureToImage().toAwtImage(),
                "png",
                File("build/reports/screens").apply { mkdirs() }.resolve("downloads-page.png"),
            )
            second.release(*held)
            waitForCount("downloaded-song", 5)
            waitForCount("queued-song", 0)
        }
    }

    @Test
    fun theQueueCanBePausedResumedAndEmptied() {
        val app = start()
        app.hold(*held)
        app.engine.start()
        window(app) {
            app.downloads.download(album.drop(2))
            waitForCount("queued-song", 3)

            click("queue-pause-all")
            waitUntil("stopped is said", 5_000) { count("queue-stopped") == 1 }
            waitForCount("download-running", 0)
            click("queue-resume-all")
            waitForCount("download-running", 2)

            // Pausing one song lets the third take its place.
            click("queue-pause")
            waitForCount("download-paused", 1)
            waitForCount("download-running", 2)
            click("queue-resume")
            waitForCount("download-paused", 0)

            click("queue-remove")
            waitForCount("queued-song", 2)
        }
    }

    @Test
    fun aFailedSongSaysWhyAndCanBeRetried() {
        val app = start()
        app.unavailable += "songAlpha"
        app.engine.start()
        window(app) {
            app.downloads.download(album.take(1))
            waitUntil("why", 10_000) {
                onAllNodesWithText("Not available on YouTube Music", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            app.unavailable.clear()
            click("queue-retry")
            waitForCount("downloaded-song", 1)
        }
    }

    @Test
    fun theDownloadedSongsCanBeSortedAndPlayed() {
        val app = start()
        app.engine.start()
        window(app) {
            // Downloaded one by one, so "date" has an order: Bravo, then Alpha.
            app.downloads.download(listOf(album[1]))
            waitForCount("downloaded-song", 1)
            app.downloads.download(listOf(album[0]))
            waitForCount("downloaded-song", 2)

            onNodeWithTag("playlist-play").performClick()
            waitUntil("playing", 5_000) { engine.loads.isNotEmpty() }
            // Newest first by default.
            assertEquals(listOf("songAlpha", "songBravo"), player.queue.state.value.entries.map { it.track.id })
        }
    }

    @Test
    fun anEmptyPageSaysHowToDownload() {
        val app = start()
        window(app) {
            waitUntil("hint", 10_000) {
                onAllNodesWithText("No downloaded music yet", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
        }
    }
}

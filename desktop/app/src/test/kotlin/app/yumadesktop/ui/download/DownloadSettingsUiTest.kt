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
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.datastore.preferences.core.mutablePreferencesOf
import app.yumadesktop.AppContent
import app.yumadesktop.download.DownloadFixture
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.DownloadLikedSongsKey
import app.yumadesktop.settings.DownloadQualityKey
import app.yumadesktop.settings.LowDataModeKey
import app.yumadesktop.stream.AudioQuality
import app.yumadesktop.stream.AudioQualityKey
import app.yumadesktop.stream.downloadQuality
import app.yumadesktop.ui.images.createImageLoader
import app.yumadesktop.ui.settings.AppStorage
import app.yumadesktop.ui.settings.SettingsPage
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.shell.ShellState
import app.yumadesktop.ui.theme.ThemeSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO

/** Done check of task 9.8: each download setting, and "Remove all downloads". */
@OptIn(ExperimentalTestApi::class)
class DownloadSettingsUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val fixture by lazy { DownloadFixture(temp.root, saved) }

    @After
    fun tearDown() {
        fixture.close()
        saved.close()
    }

    private fun downloadTwo() =
        runBlocking {
            fixture.engine.start().join()
            fixture.downloads.download(listOf(savedTrack("one", "Alpha"), savedTrack("two", "Bravo")))
            withTimeout(10_000) { fixture.downloads.done.first { it.size == 2 } }
        }

    private fun window(block: ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = 1200, height = 900) {
            val navigator = Navigator().apply { navigate(Screen.Settings) }
            val shell = ShellState().apply { wantedSettingsPage = SettingsPage.STORAGE }
            setContent {
                AppContent(
                    ThemeSettings(DarkMode.ON),
                    navigator,
                    shell = shell,
                    settings = saved.settings,
                    library = saved.library,
                    downloads = fixture.downloads,
                    storage = AppStorage(images = { createImageLoader(File(temp.root, "cache")) }, dataFolder = temp.root),
                )
            }
            block()
        }

    private fun ComposeUiTest.waitFor(tag: String) =
        waitUntil(tag, 10_000) { onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun downloadQualityFollowsPlayingUnlessChosen() {
        val playingHigh = mutablePreferencesOf(AudioQualityKey to AudioQuality.HIGH.name)
        assertEquals(AudioQuality.HIGH, downloadQuality(playingHigh))
        playingHigh[DownloadQualityKey] = "SAME"
        assertEquals(AudioQuality.HIGH, downloadQuality(playingHigh))
        playingHigh[DownloadQualityKey] = AudioQuality.LOW.name
        assertEquals(AudioQuality.LOW, downloadQuality(playingHigh))
        playingHigh[DownloadQualityKey] = AudioQuality.HIGH.name
        playingHigh[LowDataModeKey] = true
        assertEquals(AudioQuality.LOW, downloadQuality(playingHigh))
    }

    @Test
    fun theSettingsAreThereAndSaved() {
        downloadTwo()
        window {
            waitFor("downloads-space")
            onNodeWithText("Downloads use", substring = true).assertExists()
            onNodeWithTag("setting-download-liked").performScrollTo().performClick()
            waitUntil(timeoutMillis = 10_000) { runBlocking { saved.settings.get(DownloadLikedSongsKey) } == true }

            val picture = File("build/reports/screens/download-settings.png")
            picture.parentFile.mkdirs()
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", picture)
        }
    }

    @Test
    fun removeAllAsksThenEmptiesTheFolderAndKeepsTheLibrary() {
        downloadTwo()
        // Leftovers: a half song and a cover.
        File(fixture.folder, "three.part").writeText("half")
        window {
            waitFor("downloads-remove-all")
            onNodeWithTag("downloads-remove-all").performScrollTo().performClick()
            waitForIdle()
            assertTrue("nothing goes before the answer", File(fixture.folder, "one.webm").isFile)

            onAllNodesWithText("Remove all downloads").onLast().performClick()

            waitUntil("folder empty", 10_000) { fixture.folder.list().orEmpty().isEmpty() }
        }
        runBlocking {
            assertTrue(fixture.store.downloadedIds.first().isEmpty())
            assertNotNull(saved.database.getSongById("one"))
            assertNotNull(saved.database.getSongById("two"))
        }
    }

    @Test
    fun likedSongsAreDownloadedOnlyWhenSwitchedOn() =
        runBlocking {
            fixture.engine.start().join()
            fixture.downloads.followLikes(saved.library.likes, saved.settings)

            saved.library.likes.toggle(savedTrack("one", "Alpha")).join() // off, as at first
            saved.settings.set(DownloadLikedSongsKey, true)
            saved.library.likes.toggle(savedTrack("two", "Bravo")).join()

            withTimeout(10_000) { fixture.downloads.done.first { "two" in it } }
            assertFalse("one" in fixture.downloads.done.value)
            assertTrue(fixture.store.queued().isEmpty())
        }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.download

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.download.DownloadFixture
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.online.FakeOnlineApi
import app.yumadesktop.online.HomeController
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.theme.ThemeSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Task 9.7: without the internet, Home says so and leads to the downloaded songs. */
@OptIn(ExperimentalTestApi::class)
class OfflineUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val fixture by lazy { DownloadFixture(temp.root, saved) }
    private val home by lazy { HomeController(FakeOnlineApi().apply { offline = true }, saved.library) }

    @After
    fun tearDown() {
        home.close()
        fixture.close()
        saved.close()
    }

    private fun window(block: ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = 1200, height = 900) {
            val navigator = Navigator()
            setContent {
                AppContent(
                    ThemeSettings(DarkMode.ON),
                    navigator,
                    library = saved.library,
                    downloads = fixture.downloads,
                    home = home,
                )
            }
            block()
        }

    private fun ComposeUiTest.count(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun ComposeUiTest.waitFor(tag: String) = waitUntil(tag, 10_000) { count(tag) > 0 }

    @Test
    fun homeLeadsToTheDownloadedSongs() {
        runBlocking {
            fixture.engine.start().join()
            fixture.downloads.download(listOf(savedTrack("one", "Alpha")))
            withTimeout(10_000) { fixture.downloads.done.first { "one" in it } }
        }
        window {
            waitFor("home-failed")
            waitFor("open-downloads")

            onNodeWithTag("open-downloads").performClick()

            waitFor("downloaded-song")
        }
    }

    @Test
    fun withNothingDownloadedThereIsNoShortcut() {
        window {
            waitFor("home-failed")
            assertEquals(0, count("open-downloads"))
        }
    }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.online

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.di.appModules
import app.yumadesktop.library.Library
import app.yumadesktop.platform.AppPaths
import app.yumadesktop.player.PlayerController
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.items.Online
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koin.dsl.koinApplication
import java.io.File
import javax.imageio.ImageIO

/** Done check of task 5.9: Explore, new releases, charts and a mood's page with real data. */
@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class ExploreNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun everyPageOpensWithRealData() {
        val paths = AppPaths(temp.newFolder("data")).apply { createDirectories() }
        val app = koinApplication { modules(appModules(paths)) }
        val player = app.koin.get<PlayerController>()
        val settings = app.koin.get<SettingsStore>()
        val library = app.koin.get<Library>()
        val online = app.koin.get<Online>()
        SingletonImageLoader.setUnsafe(app.koin.get<ImageLoader>())
        player.setVolume(0f)
        try {
            runDesktopComposeUiTest(width = 1280, height = 900) {
                val navigator = Navigator().apply { navigate(Screen.Explore) }
                setContent {
                    AppContent(ThemeSettings(DarkMode.ON), navigator, player = player, library = library, online = online)
                }
                waitFor("mood-button")
                println("explore: ${count("mood-button")} moods on screen")
                screenshot("explore-real")

                onAllNodesWithTag("mood-button").onFirst().performClick()
                val mood = navigator.current as Screen.Browse
                waitUntil("mood rows", 30_000) { count("card") + count("row-song") > 0 }
                println("browse ${mood.title}: ${count("shelf")} rows, ${count("card")} cards, ${count("row-song")} songs")
                screenshot("browse-real")
                runOnIdle { navigator.back() }

                waitFor("explore-new-releases")
                onNodeWithTag("explore-new-releases").performClick()
                waitFor("new-releases-grid")
                waitFor("card")
                println("new releases: ${count("card")} cards on screen, singles tab ${count("release-tab-singles")}")
                screenshot("new-releases-real")
                runOnIdle { navigator.back() }

                waitFor("explore-charts")
                onNodeWithTag("explore-charts").performClick()
                waitFor("charts-list")
                waitUntil("chart rows", 30_000) { count("card") + count("row-song") > 0 }
                println("charts: ${count("shelf") + count("song-shelf")} rows, ${count("card")} cards, ${count("row-song")} songs")
                screenshot("charts-real")
            }
        } finally {
            player.close()
            app.close()
            runBlocking { settings.close() }
        }
    }

    private fun ComposeUiTest.count(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().size

    private fun ComposeUiTest.waitFor(tag: String) = waitUntil(tag, 30_000) { count(tag) > 0 }

    /** Waits a moment first, so that covers have loaded. */
    private fun ComposeUiTest.screenshot(name: String) {
        val until = System.currentTimeMillis() + 4_000
        waitUntil("covers", 10_000) { System.currentTimeMillis() > until }
        File("build/screenshots").mkdirs()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/screenshots/$name.png"))
    }
}

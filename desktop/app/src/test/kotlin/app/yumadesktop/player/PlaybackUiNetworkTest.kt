/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.input.key.Key
import app.yumadesktop.AppContent
import app.yumadesktop.di.appModules
import app.yumadesktop.platform.AppPaths
import app.yumadesktop.search.SearchController
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koin.dsl.koinApplication
import java.io.File
import javax.imageio.ImageIO

/**
 * Done check of tasks 2.4 and 2.5 with the app's real parts: real YouTube Music, the real stream
 * resolver and libmpv on the real audio device, with the volume at zero so nothing is heard.
 * Screenshots go to build/screenshots (rendered off-screen). Run with `gradlew :app:networkTest`.
 */
@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class PlaybackUiNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun searchClickPlaysAndTheBarFollows() {
        val paths = AppPaths(temp.newFolder("data")).apply { createDirectories() }
        val app = koinApplication { modules(appModules(paths)) }
        val search = app.koin.get<SearchController>()
        val player = app.koin.get<PlayerController>()
        val settings = app.koin.get<SettingsStore>()
        SingletonImageLoader.setUnsafe(app.koin.get<ImageLoader>())
        player.setVolume(0f)
        val screenshots = File("build/screenshots").apply { mkdirs() }
        try {
            runDesktopComposeUiTest(width = 1200, height = 780) {
                val navigator = Navigator().apply { navigate(Screen.Search) }
                setContent { AppContent(ThemeSettings(DarkMode.ON), navigator, search, player) }

                onNodeWithTag("search-box").performTextInput("Adele")
                onNodeWithTag("search-box").performKeyInput { pressKey(Key.Enter) }
                waitUntil("results", 30_000) { onAllNodesWithTag("result-row").fetchSemanticsNodes().isNotEmpty() }
                onAllNodesWithTag("result-row").onFirst().performClick()

                val first = playsFor(player, 6_000)
                println("clicked: ${first.title} by ${first.artists}, ${player.durationMs.value} ms")
                assertEquals(Screen.Search, navigator.current)
                waitUntil("title in the bar", 5_000) { textOf("playing-title").contains(first.title) }
                waitUntil("time in the bar", 5_000) { textOf("position").contains("0:0") }
                assertTrue("duration in the bar", textOf("duration").contains(":"))
                assertTrue("queue has the other results", player.queue.state.value.entries.size >= 10)
                waitForCovers()
                save(screenshots, "now-playing")

                // Seeking in a real stream.
                player.seekTo(60_000)
                waitUntil("after the seek", 20_000) { player.positionMs.value in 61_000..90_000 }
                println("seeked, now at ${player.positionMs.value} ms")

                onNodeWithTag("next").performClick()
                val second = playsFor(player, 3_000)
                println("next: ${second.title}")
                assertTrue(second.id != first.id)
                waitUntil("second title", 5_000) { textOf("playing-title").contains(second.title) }

                onNodeWithTag("play-pause").performClick()
                waitUntil("paused", 5_000) { player.state.value.status == PlaybackStatus.PAUSED }
                val at = player.positionMs.value
                Thread.sleep(700)
                assertTrue("not moving while paused", kotlin.math.abs(player.positionMs.value - at) < 100)
                onNodeWithTag("play-pause").performClick()
                waitUntil("playing again", 5_000) { player.positionMs.value > at + 500 }
            }
        } finally {
            player.close()
            search.close()
            app.close()
            runBlocking { settings.close() }
        }
    }

    /** Waits until the current song has played [ms] milliseconds without a problem. */
    private fun ComposeUiTest.playsFor(
        player: PlayerController,
        ms: Long,
    ): Track {
        waitUntil("playing", 45_000) {
            assertNull("problem", player.state.value.problem)
            player.state.value.status == PlaybackStatus.PLAYING && player.positionMs.value >= ms
        }
        return player.queue.state.value.current!!.track
    }

    private fun ComposeUiTest.textOf(tag: String): String =
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().joinToString { it.config.toString() }

    /** Covers load from the internet: give them a moment before the picture is taken. */
    private fun ComposeUiTest.waitForCovers() {
        repeat(30) {
            Thread.sleep(100)
            waitForIdle()
        }
    }

    private fun ComposeUiTest.save(
        folder: File,
        name: String,
    ) {
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(folder, "$name.png"))
    }
}

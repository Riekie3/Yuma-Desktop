/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.online

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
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
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.di.appModules
import app.yumadesktop.library.Library
import app.yumadesktop.platform.AppPaths
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerController
import app.yumadesktop.search.SearchController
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koin.dsl.koinApplication
import java.io.File
import javax.imageio.ImageIO

/**
 * Done check of task 5.4 with the app's real parts: open an album and an artist from search and
 * play all, with the volume at zero. Screenshots go to build/screenshots (rendered off-screen).
 */
@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class AlbumArtistNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun opensAnAlbumAndAnArtistFromSearchAndPlaysAll() {
        val paths = AppPaths(temp.newFolder("data")).apply { createDirectories() }
        val app = koinApplication { modules(appModules(paths)) }
        val search = app.koin.get<SearchController>()
        val player = app.koin.get<PlayerController>()
        val settings = app.koin.get<SettingsStore>()
        val library = app.koin.get<Library>()
        val online = app.koin.get<Online>()
        SingletonImageLoader.setUnsafe(app.koin.get<ImageLoader>())
        player.setVolume(0f)
        val screenshots = File("build/screenshots").apply { mkdirs() }
        try {
            runDesktopComposeUiTest(width = 1280, height = 900) {
                val navigator = Navigator().apply { navigate(Screen.Search) }
                setContent {
                    AppContent(ThemeSettings(DarkMode.ON), navigator, search, player, library = library, online = online)
                }
                onNodeWithTag("search-box").performTextInput("Adele 30")
                onNodeWithTag("search-box").performKeyInput { pressKey(Key.Enter) }
                waitUntil("results", 30_000) { onAllNodesWithTag("result-row").fetchSemanticsNodes().isNotEmpty() }

                // An album.
                onNodeWithTag("tab-albums").performClick()
                waitUntil("albums", 30_000) {
                    search.state.value.current.page != null && onAllNodesWithTag("result-row").fetchSemanticsNodes().isNotEmpty()
                }
                onAllNodesWithTag("result-row").onFirst().performClick()
                waitUntil("album page", 30_000) { onAllNodesWithTag("album-song").fetchSemanticsNodes().isNotEmpty() }
                println("album: ${navigator.current}")
                settle()
                save(screenshots, "album-real")
                onNodeWithTag("album-play").performClick()
                val first = playsFor(player, 4_000)
                val queued = player.queue.state.value.entries.map { it.track }
                println("album plays: ${first.first}; ${queued.size} songs queued: ${queued.take(4).map { it.title }}")
                assertTrue("album songs queued", queued.size >= 3)
                assertTrue("one album", queued.all { it.albumId != null })

                // An artist.
                onNodeWithTag("nav-back").performClick()
                onNodeWithTag("tab-artists").performClick()
                waitUntil("artists", 30_000) {
                    onAllNodesWithTag("result-row").fetchSemanticsNodes().isNotEmpty() &&
                        search.state.value.tab.name == "ARTISTS" && search.state.value.current.page != null
                }
                onAllNodesWithTag("result-row").onFirst().performClick()
                waitUntil("artist page", 30_000) { onAllNodesWithTag("artist-name").fetchSemanticsNodes().isNotEmpty() }
                println("artist: ${navigator.current}")
                settle()
                save(screenshots, "artist-real")
                val before = player.queue.state.value.current?.track?.id
                onNodeWithTag("artist-play").performClick()
                waitUntil("artist queue", 30_000) { player.queue.state.value.current?.track?.id != before }
                val second = playsFor(player, 4_000)
                println("artist plays: ${second.first}; ${player.queue.state.value.entries.size} songs queued")
                assertTrue("artist songs queued", player.queue.state.value.entries.size >= 5)

                // Everything of the first row.
                if (onAllNodesWithTag("see-all").fetchSemanticsNodes().isNotEmpty()) {
                    onAllNodesWithTag("see-all").onFirst().performClick()
                    waitUntil("all songs", 30_000) { onAllNodesWithTag("items-song").fetchSemanticsNodes().isNotEmpty() }
                    println("see all: ${navigator.current}")
                }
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
    ): Pair<String, String> {
        waitUntil("playing", 60_000) {
            assertNull("problem", player.state.value.problem)
            player.state.value.status == PlaybackStatus.PLAYING && player.positionMs.value >= ms
        }
        val track = player.queue.state.value.current!!.track
        return track.title to track.artists
    }

    /** Covers load from the internet: give them a moment before the picture is taken. */
    private fun ComposeUiTest.settle() {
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

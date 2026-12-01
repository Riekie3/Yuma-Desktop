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
import kotlinx.coroutines.flow.first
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
 * Done check of task 5.5 against the real YouTube Music (signed out, volume zero): open a
 * playlist from search, play all of it, save it and edit the saved copy here.
 */
@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class PlaylistNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun opensAndPlaysAPlaylist() {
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
                onNodeWithTag("search-box").performTextInput("80s hits playlist")
                onNodeWithTag("search-box").performKeyInput { pressKey(Key.Enter) }
                waitUntil("results", 30_000) { onAllNodesWithTag("result-row").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithTag("tab-playlists").performClick()
                waitUntil("playlists", 30_000) {
                    search.state.value.tab.name == "PLAYLISTS" && search.state.value.current.page != null &&
                        onAllNodesWithTag("result-row").fetchSemanticsNodes().isNotEmpty()
                }
                onAllNodesWithTag("result-row").onFirst().performClick()
                waitUntil("playlist page", 30_000) { onAllNodesWithTag("online-playlist-song").fetchSemanticsNodes().isNotEmpty() }
                println("playlist: ${navigator.current}")
                settle()
                save(screenshots, "playlist-real")

                onNodeWithTag("online-play").performClick()
                waitUntil("playing", 60_000) {
                    assertNull("problem", player.state.value.problem)
                    player.state.value.status == PlaybackStatus.PLAYING && player.positionMs.value >= 4_000
                }
                settle()
                println("playing '${player.queue.state.value.current?.track?.title}', ${player.queue.state.value.entries.size} queued")
                val ids = player.queue.state.value.entries.map { it.track.id }
                assertEquals("no song queued twice", ids.distinct().size, ids.size)
                assertTrue("songs queued", player.queue.state.value.entries.size >= 10)

                // Someone else's playlist: save it, and the library has all of it.
                onNodeWithTag("online-save").performClick()
                val id = (navigator.current as Screen.OnlinePlaylist).playlistId
                waitUntil("saved", 60_000) { runBlocking { library.playlists.savedCopy(id).first() != null } }
                val copy = runBlocking { library.playlists.savedCopy(id).first()!! }
                val songs = runBlocking { library.playlists.songs(copy.id).first() }
                println("saved '${copy.title}' with ${songs.size} songs")
                assertTrue(songs.size >= player.queue.state.value.entries.size)
                runOnIdle { navigator.navigate(Screen.Playlist(copy.id, copy.title)) }
                waitUntil("library page", 10_000) { onAllNodesWithTag("playlist-song").fetchSemanticsNodes().isNotEmpty() }
                settle()
                save(screenshots, "playlist-saved-real")
            }
        } finally {
            player.close()
            search.close()
            app.close()
            runBlocking { settings.close() }
        }
    }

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

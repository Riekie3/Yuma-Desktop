/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.items

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.di.appModules
import app.yumadesktop.library.Library
import app.yumadesktop.platform.AppPaths
import app.yumadesktop.player.PlayerController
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koin.dsl.koinApplication

/** Task 5.7 against the real YouTube Music: "Add to queue" from album, artist and playlist rows. */
@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class MenusNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun menusQueueRealAlbumsArtistsAndPlaylists() {
        val paths = AppPaths(temp.newFolder("data")).apply { createDirectories() }
        val app = koinApplication { modules(appModules(paths)) }
        val search = app.koin.get<SearchController>()
        val player = app.koin.get<PlayerController>()
        val settings = app.koin.get<SettingsStore>()
        val library = app.koin.get<Library>()
        val online = app.koin.get<Online>()
        SingletonImageLoader.setUnsafe(app.koin.get<ImageLoader>())
        player.setVolume(0f)
        try {
            runDesktopComposeUiTest(width = 1280, height = 900) {
                val navigator = Navigator().apply { navigate(Screen.Search) }
                setContent {
                    AppContent(ThemeSettings(DarkMode.ON), navigator, search, player, library = library, online = online)
                }
                onNodeWithTag("search-box").performTextInput("Adele 30")
                onNodeWithTag("search-box").performKeyInput { pressKey(Key.Enter) }
                waitUntil("results", 30_000) { rows() }

                for (tab in listOf("albums", "artists", "playlists")) {
                    onNodeWithTag("tab-$tab").performClick()
                    waitUntil(tab, 30_000) {
                        search.state.value.tab.name.equals(tab, ignoreCase = true) &&
                            search.state.value.current.page != null && rows()
                    }
                    val before = player.queue.state.value.entries.size
                    onAllNodesWithTag("result-row").onFirst().performMouseInput { rightClick() }
                    waitUntil("menu", 5_000) { onAllNodesWithText("Add to queue").fetchSemanticsNodes().isNotEmpty() }
                    onNodeWithText("Add to queue").performClick()
                    waitUntil("$tab queued", 60_000) { player.queue.state.value.entries.size > before }
                    val added = player.queue.state.value.entries.drop(before).map { it.track.title }
                    println("$tab: ${added.size} songs queued, first ${added.take(3)}")
                }
            }
        } finally {
            player.close()
            search.close()
            app.close()
            runBlocking { settings.close() }
        }
    }

    private fun ComposeUiTest.rows() = onAllNodesWithTag("result-row").fetchSemanticsNodes().isNotEmpty()
}

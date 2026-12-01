/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.search

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import moe.rukamori.archivetune.innertube.models.Artist
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Blocking an artist from the search results, with made-up results and a real database (offline). */
@OptIn(ExperimentalTestApi::class)
class BlockingUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }

    // Every other result is by the artist to be blocked.
    private val source =
        FakeSearchSource(pageSize = 20, pages = 3) { position ->
            if (position % 2 == 1) Artist("Blocked Band", "UCblocked") else Artist("Good Band", "UCgood")
        }
    private val controller by lazy {
        SearchController(source, SearchHistory(saved.settings), suggestionDelayMillis = 0)
    }
    private val navigator = Navigator()

    // With a player the rows can be clicked, and read as one piece of text each.
    private val player = PlayerController(FakeStreams(), { FakeEngine() })

    @After
    fun tearDown() {
        player.close()
        controller.close()
        saved.close()
    }

    private fun window(block: ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = 1200, height = 780) {
            setContent {
                AppContent(
                    ThemeSettings(),
                    navigator,
                    controller,
                    player = player,
                    settings = saved.settings,
                    library = saved.library,
                )
            }
            runOnIdle {
                navigator.navigate(Screen.Search)
                controller.submit("Mix")
            }
            block()
        }

    private fun ComposeUiTest.rows(): List<String> =
        onAllNodesWithTag("result-row").fetchSemanticsNodes().map { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString { it.text }
        }

    private fun ComposeUiTest.block(name: String) {
        waitUntil("rows by $name", 5_000) { rows().any { name in it } }
        val index = rows().indexOfFirst { name in it }
        onAllNodesWithTag("result-row")[index].performMouseInput { rightClick() }
        onNodeWithText("Block $name").performClick()
    }

    @Test
    fun aBlockedArtistNeverAppearsAndComesBackWhenUnblocked() =
        window {
            block("Blocked Band")
            waitUntil("hidden", 5_000) { rows().isNotEmpty() && rows().none { "Blocked Band" in it } }

            // Further down, and on further pages, still none.
            repeat(6) {
                val count = controller.state.value.current.page!!.items.size / 2
                onNodeWithTag("results-list").performScrollToIndex(count - 1)
                waitForIdle()
                assertTrue(rows().none { "Blocked Band" in it })
            }
            waitUntil("all pages", 5_000) { controller.state.value.current.page!!.items.size == 60 }
            assertTrue(rows().none { "Blocked Band" in it })

            // Searching again and on another tab.
            runOnIdle { controller.submit("Other") }
            waitUntil("new results", 5_000) { rows().any { "Other songs" in it } }
            assertTrue(rows().none { "Blocked Band" in it })
            onNodeWithTag("tab-albums").performClick()
            waitUntil("albums", 5_000) { rows().any { "Other albums" in it } }
            assertTrue(rows().none { "Blocked Band" in it })

            onNodeWithTag("nav-settings").performClick()
            onNodeWithTag("settings-page-content").performClick()
            waitUntil("listed", 5_000) { onAllNodesWithTag("blocked-artist").fetchSemanticsNodes().size == 1 }
            onNodeWithTag("unblock-artist").performScrollTo().performClick()
            waitUntil("unblocked", 5_000) { onAllNodesWithTag("blocked-artist").fetchSemanticsNodes().isEmpty() }
            onNodeWithTag("nav-search").performClick()
            waitUntil("back", 5_000) { rows().any { "Blocked Band" in it } }
        }

    @Test
    fun whenEverythingIsHiddenItSaysSo() =
        window {
            block("Blocked Band")
            block("Good Band")
            waitUntil("nothing left", 5_000) {
                runCatching { onNodeWithText("No results found").assertExists() }.isSuccess
            }
            assertFalse(rows().any())
            assertTrue("asked for no endless pages", source.calls.count { it.startsWith("more") } <= 4)
        }
}

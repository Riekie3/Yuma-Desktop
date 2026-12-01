/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.search

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.shell.handleShortcut
import app.yumadesktop.ui.theme.ThemeSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The search page with made-up results (runs offline). */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class SearchScreenTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun ctrlFTypeSuggestResultsTabsAndHistory() {
        val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
        val source = FakeSearchSource(pageSize = 30)
        val controller = SearchController(source, SearchHistory(settings), suggestionDelayMillis = 0)
        try {
            runDesktopComposeUiTest(width = 1200, height = 780) {
                val navigator = Navigator()
                setContent { AppContent(ThemeSettings(), navigator, controller) }

                // Ctrl+F from the home page opens search with the cursor in the box.
                val ctrlF = KeyEvent(key = Key.F, type = KeyEventType.KeyDown, isCtrlPressed = true)
                assertTrue(runOnIdle { handleShortcut(ctrlF, navigator, controller::requestFocus) })
                waitForIdle()
                assertTrue(navigator.current == Screen.Search)
                onNodeWithTag("search-box").assertIsFocused()

                onNodeWithTag("search-box").performTextInput("Adele")
                waitForTag("suggestion-row")
                onNodeWithText("Adele two").assertExists()

                onNodeWithTag("search-box").performKeyInput { pressKey(Key.Enter) }
                waitForTag("result-row")
                onNodeWithText("Adele songs 1").assertExists()

                onNodeWithTag("tab-albums").performClick()
                waitUntilText("Adele albums 1")
                onNodeWithTag("tab-artists").performClick()
                waitUntilText("Adele artists 1")
                onNodeWithTag("tab-playlists").performClick()
                waitUntilText("Adele playlists 1")

                // Leaving and coming back keeps the results.
                onNodeWithTag("nav-home").performClick()
                onNodeWithTag("nav-search").performClick()
                onNodeWithText("Adele playlists 1").assertExists()

                // Clearing the box shows the history; clicking an entry searches again.
                onNodeWithTag("search-clear").performClick()
                waitForTag("history-row")
                onAllNodesWithTag("history-row").onFirst().assertTextContains("Adele")
                onAllNodesWithTag("history-row").onFirst().performClick()
                waitForTag("result-row")
                onNodeWithTag("search-box").assertTextContains("Adele")
            }
        } finally {
            controller.close()
            runBlocking { settings.close() }
        }
    }

    private fun ComposeUiTest.waitForTag(tag: String) =
        waitUntil("a node tagged $tag", 5_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.waitUntilText(text: String) =
        waitUntil("the text $text", 5_000) {
            runCatching { onNodeWithText(text).assertExists() }.isSuccess
        }
}

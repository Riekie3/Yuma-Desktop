/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.renderToPng
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.ui.theme.YumaTheme
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class AppShellTest {
    /** Done check of task 1.4: clicking sidebar items switches screens, wide and narrow. */
    @Test
    fun sidebarSwitchesScreensWhenWide() = clickThroughSidebar(width = 1400, sidebar = "sidebar-expanded")

    @Test
    fun sidebarSwitchesScreensWhenNarrow() = clickThroughSidebar(width = 900, sidebar = "sidebar-collapsed")

    private fun clickThroughSidebar(
        width: Int,
        sidebar: String,
    ) = runDesktopComposeUiTest(width = width, height = 700) {
        val navigator = Navigator()
        val pinned = listOf(Screen.Playlist("1", "Road trip"))
        setContent { YumaTheme { AppShell(navigator, pinned = pinned) } }

        onNodeWithTag(sidebar).assertWidthIsEqualTo(
            if (width < 1000) SidebarCollapsedWidth else SidebarWidth,
        )
        onNodeWithTag("screen-home").assertExists()
        onNodeWithTag("nav-back").assertDoesNotExist()

        onNodeWithTag("nav-search").performClick()
        onNodeWithTag("screen-search").assertExists()
        onNodeWithTag("screen-home").assertDoesNotExist()
        onNodeWithTag("nav-search").assertIsSelected()
        onNodeWithTag("screen-title").assertTextEquals("Search")

        onNodeWithTag("nav-library").performClick()
        onNodeWithTag("screen-library").assertExists()
        onNodeWithTag("screen-title").assertTextEquals("Library")

        onNodeWithTag("nav-playlist-1").performClick()
        onNodeWithTag("screen-playlist-1").assertExists()
        onNodeWithTag("screen-title").assertTextEquals("Road trip")

        onNodeWithTag("nav-back").performClick()
        onNodeWithTag("screen-library").assertExists()

        onNodeWithTag("nav-home").performClick()
        onNodeWithTag("screen-home").assertExists()
        onNodeWithTag("now-playing-bar").assertExists()
        assertEquals(Screen.Home, navigator.current)
    }

    /** Screenshots at 900 and 1400 px wide, rendered off-screen to build/screenshots. */
    @Test
    fun rendersLayoutAtBothWidths() {
        val folder = File("build/screenshots").apply { mkdirs() }
        for ((name, width, mode) in listOf(Triple("shell-900", 900, DarkMode.ON), Triple("shell-1400", 1400, DarkMode.OFF))) {
            val file = File(folder, "$name.png")
            file.delete()
            val navigator = Navigator().apply { navigate(Screen.Library) }
            renderToPng(file.path, width = width, height = 700) { AppContent(ThemeSettings(mode), navigator) }
            assertEquals(width, ImageIO.read(file).width)
        }
    }
}

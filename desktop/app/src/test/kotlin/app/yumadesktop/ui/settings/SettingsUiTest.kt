/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.SponsorBlockEnabledKey
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalTestApi::class)
class SettingsUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var settings: SettingsStore
    private val navigator = Navigator()
    private val notices = Notices()

    @Before
    fun setUp() {
        settings = SettingsStore(File(temp.root, "s.preferences_pb"))
    }

    @After
    fun tearDown() = runBlocking { settings.close() }

    private fun saved() = runBlocking { settings.get(SponsorBlockEnabledKey) }

    @Test
    fun theSidebarOpensSettingsAndSwitchesAreSaved() =
        runDesktopComposeUiTest(width = 1100, height = 700) {
            setContent { AppContent(ThemeSettings(), navigator, settings = settings, notices = notices) }
            onNodeWithTag("nav-settings").performClick()
            assertEquals(Screen.Settings, navigator.current)
            onNodeWithTag("screen-title").assertTextEquals("Settings")
            waitUntil("read") { onAllNodes(hasText("Use SponsorBlock")).fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
            onNodeWithTag("setting-sponsorblock").assertIsOn().performClick()
            waitUntil("saved") { saved() == false }
        }

    @Test
    fun aNoticePopsUp() =
        runDesktopComposeUiTest(width = 1100, height = 700) {
            setContent { AppContent(ThemeSettings(), navigator, settings = settings, notices = notices) }
            waitForIdle()
            notices.show(Notice.SkippedPart(nonMusicOnly = true))
            waitUntil("shown") { onAllNodes(hasText("Skipped non-music section")).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("notice").assertIsDisplayed()
        }
}

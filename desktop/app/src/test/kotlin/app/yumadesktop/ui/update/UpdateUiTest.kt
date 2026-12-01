/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.update

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.UpdateCheckEnabledKey
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.update.UpdateApi
import app.yumadesktop.update.UpdateChecker
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Task 7.5, the done check: with a fake higher version tag, the banner shows. */
@OptIn(ExperimentalTestApi::class)
class UpdateUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val settings by lazy { SettingsStore(File(temp.root, "settings.preferences_pb")) }
    private var tags = listOf("v0.3.0", "v9.9.9")
    private var asked = 0
    private val checkers = mutableListOf<UpdateChecker>()

    private fun checker() =
        UpdateChecker(
            UpdateApi {
                asked++
                tags
            },
            settings,
            "0.3.0",
        ).also { checkers += it }

    private class RecordingLinks : UriHandler {
        val opened = mutableListOf<String>()

        override fun openUri(uri: String) {
            opened += uri
        }
    }

    @After
    fun tearDown() {
        checkers.forEach { it.close() }
        runBlocking { settings.close() }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.shown(tag: String) = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun aHigherVersionShowsTheBannerAndDownloadOpensItsPage() =
        runDesktopComposeUiTest(width = 1000, height = 700) {
            val updates = checker()
            val links = RecordingLinks()
            setContent {
                CompositionLocalProvider(LocalUriHandler provides links) {
                    AppContent(ThemeSettings(), Navigator(), settings = settings, updates = updates)
                }
            }
            assertFalse(shown("update-banner"))

            updates.checkOnStart()
            waitUntil("banner", 10_000) { shown("update-banner") }
            onNodeWithTag("update-banner-text").assertTextContains("9.9.9", substring = true)

            onNodeWithTag("update-download").performClick()
            assertEquals(listOf("https://github.com/Riekie3/Yuma-Desktop/releases/tag/v9.9.9"), links.opened)

            onNodeWithTag("update-dismiss").performClick()
            waitUntil("banner gone", 10_000) { !shown("update-banner") }
        }

    @Test
    fun nothingShowsWhenThereIsNoNewerVersion() =
        runDesktopComposeUiTest(width = 1000, height = 700) {
            tags = listOf("v0.3.0", "v0.2.0")
            val updates = checker()
            setContent { AppContent(ThemeSettings(), Navigator(), settings = settings, updates = updates) }
            runBlocking { updates.checkOnStart().join() }
            waitForIdle()
            assertEquals(1, asked)
            assertFalse(shown("update-banner"))
        }

    @Test
    fun aboutCanSwitchTheCheckOffAndCheckNow() =
        runDesktopComposeUiTest(width = 1000, height = 900) {
            val updates = checker()
            val navigator = Navigator().apply { navigate(Screen.Settings) }
            setContent { AppContent(ThemeSettings(), navigator, settings = settings, updates = updates) }
            waitUntil("about page button", 10_000) { shown("settings-page-about") }
            onNodeWithTag("settings-page-about").performClick()
            waitUntil("update switch", 10_000) { shown("setting-update-check") }

            onNodeWithTag("setting-update-check").performScrollTo().performClick()
            waitUntil("switched off", 10_000) { runBlocking { settings.get(UpdateCheckEnabledKey) } == false }

            // "Check now" works even when the check at start is off, and says what it found.
            onNodeWithTag("update-check-now").performScrollTo().performClick()
            waitUntil("result", 10_000) { shown("update-check-result") }
            onNodeWithTag("update-check-result").assertTextContains("9.9.9", substring = true)
            assertTrue(shown("update-banner"))
        }
}

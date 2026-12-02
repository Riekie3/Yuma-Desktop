/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.datastore.preferences.core.Preferences
import app.yumadesktop.settings.AudioNormalizationKey
import app.yumadesktop.settings.AutoSkipNextOnErrorKey
import app.yumadesktop.settings.LowDataModeKey
import app.yumadesktop.settings.SkipSilenceKey
import app.yumadesktop.stream.AudioQualityKey
import kotlinx.coroutines.flow.first
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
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

    private fun <T> saved(read: (Preferences) -> T): T = runBlocking { read(settings.data.first()) }

    @OptIn(ExperimentalTestApi::class)
    private fun ComposeUiTest.captureToImage(file: File) {
        waitForIdle()
        val image = onRoot().captureToImage().asSkiaBitmap()
        val data = Image.makeFromBitmap(image).encodeToData(EncodedImageFormat.PNG)!!
        file.writeBytes(data.bytes)
    }

    @Test
    fun theSidebarOpensSettingsAndSwitchesAreSaved() =
        runDesktopComposeUiTest(width = 1100, height = 700) {
            setContent { AppContent(ThemeSettings(), navigator, settings = settings, notices = notices) }
            onNodeWithTag("nav-settings").performClick()
            waitUntil("Settings opens", 5_000) { navigator.current == Screen.Settings }
            assertEquals(Screen.Settings, navigator.current)
            onNodeWithTag("screen-title").assertTextEquals("Settings")
            onNodeWithTag("settings-page-player").performClick()
            waitUntil("read", 10_000) { onAllNodes(hasText("Use SponsorBlock")).fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
            onNodeWithTag("setting-sponsorblock").performScrollTo().assertIsOn().performClick()
            waitUntil("saved", 10_000) { saved() == false }
        }

    private fun ComposeUiTest.tap(tag: String) = onNodeWithTag(tag).performScrollTo().performClick()

    @Test
    fun theNetworkSettingsAreSavedOnlyOnApply() =
        runDesktopComposeUiTest(width = 900, height = 600) {
            navigator.navigate(Screen.Settings)
            setContent { AppContent(ThemeSettings(), navigator, settings = settings, notices = notices) }
            onNodeWithTag("settings-page-network").performClick()
            waitUntil("read", 10_000) { onAllNodesWithTag("setting-proxy").fetchSemanticsNodes().isNotEmpty() }
            tap("setting-proxy")
            tap("proxy-type-SOCKS")
            onNodeWithTag("proxy-host").performScrollTo().performTextInput("10.0.0.1")
            onNodeWithTag("network-status").assertTextContains("not used yet", substring = true)
            onNodeWithTag("proxy-port").performScrollTo().performTextInput("10x80")
            onNodeWithTag("proxy-password").performScrollTo().performTextInput("secret")
            val onScreen = onNodeWithTag("proxy-password").fetchSemanticsNode().config[SemanticsProperties.EditableText]
            assertEquals("the password is hidden", "•".repeat(6), onScreen.text)
            tap("setting-dns")
            tap("dns-provider-Quad9")
            assertEquals("nothing saved yet", NetworkForm(), saved(NetworkForm::from))
            tap("network-apply")
            val expected =
                NetworkForm(
                    proxyOn = true,
                    type = "SOCKS",
                    host = "10.0.0.1",
                    port = "1080",
                    password = "secret",
                    dnsOn = true,
                    provider = "Quad9",
                )
            waitUntil("saved", 10_000) { saved(NetworkForm::from) == expected }
            waitUntil("said so", 10_000) { onAllNodes(hasText("Saved.", substring = true)).fetchSemanticsNodes().isNotEmpty() }

            // Space typed into a box is text, not play/pause.
            val shot = File("build/screenshots/settings-900.png").apply { parentFile.mkdirs() }
            captureToImage(shot)
        }

    @Test
    fun theOtherSwitchesAndQualityAreSaved() =
        runDesktopComposeUiTest(width = 1100, height = 700) {
            navigator.navigate(Screen.Settings)
            setContent { AppContent(ThemeSettings(), navigator, settings = settings, notices = notices) }
            onNodeWithTag("settings-page-player").performClick()
            waitUntil("read", 10_000) { onAllNodesWithTag("setting-quality-HIGH").fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
            tap("setting-normalization")
            tap("setting-skip-silence")
            tap("setting-auto-skip")
            tap("setting-quality-HIGH")
            tap("setting-low-data")
            waitUntil("saved", 10_000) {
                saved { p ->
                    p[AudioNormalizationKey] == false && p[SkipSilenceKey] == true && p[AutoSkipNextOnErrorKey] == false &&
                        p[AudioQualityKey] == "HIGH" && p[LowDataModeKey] == true
                }
            }
            waitUntil("greyed out", 10_000) { onAllNodes(hasText("so songs play at low quality", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("setting-quality-LOW").assertIsNotEnabled()
        }

    @Test
    fun aNoticePopsUp() =
        runDesktopComposeUiTest(width = 1100, height = 700) {
            setContent { AppContent(ThemeSettings(), navigator, settings = settings, notices = notices) }
            waitForIdle()
            notices.show(Notice.SkippedPart(nonMusicOnly = true))
            waitUntil("shown", 10_000) { onAllNodes(hasText("Skipped non-music section")).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("notice").assertIsDisplayed()
        }
}

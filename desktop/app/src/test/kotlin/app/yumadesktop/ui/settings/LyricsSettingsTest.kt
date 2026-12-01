/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.EnableKugouKey
import app.yumadesktop.settings.LyricsProviderOrderKey
import app.yumadesktop.settings.PreferredLyricsProvider
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.deserializeLyricsProviderOrder
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.ui.theme.YumaTheme
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Tasks 6.1 and on: the Lyrics page of Settings. */
@OptIn(ExperimentalTestApi::class)
class LyricsSettingsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val settings by lazy { SettingsStore(File(folder.root, "settings.preferences_pb")) }

    private fun ComposeUiTest.page() {
        setContent {
            YumaTheme(ThemeSettings(DarkMode.ON)) {
                Surface(Modifier.fillMaxSize()) { SettingsScreen(settings) }
            }
        }
        onNodeWithTag("settings-page-lyrics").performClick()
        waitUntil("providers", 10_000) { onAllNodes(hasTestTag("lyrics-up-KUGOU")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        val image = onAllNodes(isRoot()).onLast().captureToImage().asSkiaBitmap()
        val file = File("build/screenshots/$name.png").apply { parentFile.mkdirs() }
        file.writeBytes(Image.makeFromBitmap(image).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    private fun order() = runBlocking { deserializeLyricsProviderOrder(settings.get(LyricsProviderOrderKey)) }

    @Test
    fun providersCanBePutInOrderAndSwitchedOff() =
        runDesktopComposeUiTest(width = 900, height = 900) {
            page()
            onNodeWithTag("lyrics-up-BETTER_LYRICS").assertIsNotEnabled()
            onNodeWithTag("lyrics-down-UNISON").assertIsNotEnabled()

            val kugou = order().indexOf(PreferredLyricsProvider.KUGOU)
            onNodeWithTag("lyrics-up-KUGOU").performClick()
            waitUntil("moved", 10_000) { order().indexOf(PreferredLyricsProvider.KUGOU) == kugou - 1 }
            assertEquals(PreferredLyricsProvider.entries.size, order().size)

            waitUntil("switch ready", 10_000) {
                onAllNodes(hasTestTag("lyrics-provider-KUGOU") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithTag("lyrics-provider-KUGOU").performClick()
            waitUntil("switched off", 10_000) { runBlocking { settings.get(EnableKugouKey) } == false }
            shot("lyrics-settings")
        }
}

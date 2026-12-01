/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.yds

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.DisableAnimationsKey
import app.yumadesktop.settings.DisableBlurKey
import app.yumadesktop.settings.DynamicThemeKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.ui.theme.YumaTheme
import app.yumadesktop.ui.theme.themeSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Task 5.1: the design system. */
@OptIn(ExperimentalTestApi::class)
class YdsTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun galleryShowsEveryComponent() {
        for ((name, theme) in listOf(
            "yds-gallery-dark" to ThemeSettings(DarkMode.ON),
            "yds-gallery-light" to ThemeSettings(DarkMode.OFF),
            "yds-gallery-lightweight" to ThemeSettings(DarkMode.ON, disableAnimations = true, disableBlur = true),
        )) {
            runDesktopComposeUiTest(width = 1180, height = 1210) {
                setContent { YumaTheme(theme) { YdsGallery() } }
                waitUntil("pictures", 10_000) {
                    onAllNodes(hasTestTag("mascot-Shrug")).fetchSemanticsNodes().isNotEmpty()
                }
                waitUntil("shimmer", 10_000) { onAllNodes(hasTestTag("loading")).fetchSemanticsNodes().isNotEmpty() }
                // Pictures are decoded off the UI thread; give them a moment.
                Thread.sleep(1_000)
                waitForIdle()
                val image = onAllNodes(isRoot()).onLast().captureToImage().asSkiaBitmap()
                val file = File("build/screenshots/$name.png").apply { parentFile.mkdirs() }
                file.writeBytes(Image.makeFromBitmap(image).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }

    @Test
    fun coverColoursFollowTheCover() {
        val blue = ArtworkColors.themeColor(stripes(listOf(Color(0xFF1565C0), Color(0xFF1565C0), Color(0xFF101010))))
        assertTrue("$blue is blue", blue.blue > blue.red && blue.blue > blue.green)
        val gradient = ArtworkColors.gradient(stripes(listOf(Color(0xFFD32F2F), Color(0xFFD32F2F), Color(0xFF212121))))
        assertEquals(6, gradient.size)
        assertTrue("the first colour is red", gradient.first().red > gradient.first().blue)
        val grey = ArtworkColors.gradient(stripes(listOf(Color(0xFF808080), Color(0xFF303030))))
        assertTrue("a grey cover gives greys", grey.all { it.red == it.green && it.green == it.blue })
        val hsv = colorToHsv(0xFF00FF00.toInt())
        assertEquals(120f, hsv[0], 0.5f)
        assertEquals(Color(0xFF00FF00), hsvToColor(hsv))
    }

    @Test
    fun appearanceSettingsAreRead() =
        runBlocking {
            val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
            val defaults = settings.themeSettings.first()
            assertTrue(defaults.dynamicTheme && !defaults.disableAnimations && !defaults.disableBlur)
            settings.set(DisableAnimationsKey, true)
            settings.set(DisableBlurKey, true)
            settings.set(DynamicThemeKey, false)
            val changed = settings.themeSettings.first()
            assertTrue(!changed.dynamicTheme && changed.disableAnimations && changed.disableBlur)
            settings.close()
        }
}

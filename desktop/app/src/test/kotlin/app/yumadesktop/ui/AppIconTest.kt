/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.ui.settings.AboutSettings
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.ui.theme.YumaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO

/** Task 8.1: the app's own icon files are there, in the sizes Windows asks for, and About shows it. */
@OptIn(ExperimentalTestApi::class)
class AppIconTest {
    private val icons = File(System.getProperty("user.dir"), "icons")

    @Test
    fun theIcoHasTheSizesWindowsUses() {
        val bytes = File(icons, "yuma.ico").readBytes()
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("reserved", 0, header.getShort(0).toInt())
        assertEquals("type: icon", 1, header.getShort(2).toInt())
        val count = header.getShort(4).toInt()
        val sizes =
            (0 until count)
                .map { i ->
                    val width = bytes[6 + i * 16].toInt() and 0xFF
                    if (width == 0) 256 else width // 0 means 256 in the file
                }.toSet()
        assertEquals(setOf(16, 24, 32, 48, 64, 128, 256), sizes)
    }

    @Test
    fun theOriginalIsBigAndSquare() {
        val image = ImageIO.read(File(icons, "yuma.png"))
        assertEquals(image.width, image.height)
        assertTrue("${image.width} px", image.width >= 512)
    }

    @Test
    fun theWindowIconIsPackagedAsAResource() {
        val image = ImageIO.read(File(System.getProperty("user.dir"), "src/main/composeResources/drawable/yuma_app_icon.png"))
        assertEquals(256, image.width)
        assertEquals(256, image.height)
    }

    @Test
    fun aboutShowsTheAppIcon() =
        runDesktopComposeUiTest(width = 800, height = 600) {
            setContent { YumaTheme(ThemeSettings()) { androidx.compose.foundation.layout.Column { AboutSettings(version = "1.0.0") } } }
            waitUntil("icon", 10_000) { onAllNodes(hasTestTag("about-icon")).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("about-icon").assertIsDisplayed()
        }
}

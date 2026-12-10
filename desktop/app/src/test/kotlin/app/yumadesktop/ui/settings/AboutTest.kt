/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.ui.theme.YumaTheme
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Task 5.14: About and credits. */
@OptIn(ExperimentalTestApi::class)
class AboutTest {
    private val opened = CopyOnWriteArrayList<String>()

    private val browser =
        object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }

    private fun ComposeUiTest.page() {
        setContent {
            YumaTheme(ThemeSettings(DarkMode.ON)) {
                Surface(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalUriHandler provides browser) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                            AboutSettings(version = "9.8.7")
                        }
                    }
                }
            }
        }
        waitUntil("contributors", 10_000) {
            onAllNodes(hasTestTag("contributor-MomenAhmed05")).fetchSemanticsNodes().isNotEmpty()
        }
        waitUntil("text", 10_000) { onAllNodes(hasText("Version 9.8.7")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        val image = onAllNodes(isRoot()).onLast().captureToImage().asSkiaBitmap()
        val file = File("build/screenshots/$name.png").apply { parentFile.mkdirs() }
        file.writeBytes(Image.makeFromBitmap(image).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    @Test
    fun saysWhatTheAppIsAndWhoMadeWhatItIsBuiltOn() =
        runDesktopComposeUiTest(width = 700, height = 2020) {
            page()
            onNodeWithTag("about-version").assertTextEquals("Version 9.8.7")
            onNodeWithTag("about-unofficial")
                .assertTextEquals("Unofficial, not affiliated with YouTube, Google or Spotify.")
            onNodeWithTag("about-author").assertTextContains("by Rie", substring = true)
            onNodeWithTag("about-licence-notice").assertTextContains("GNU General Public License, version 3", substring = true)
            for (name in listOf("YumaPlayer", "ArchiveTune", "Metrolist", "SimpMusic")) {
                assertEquals(name, 1, onAllNodesWithTag("credit-$name").fetchSemanticsNodes().size)
            }
            for (name in listOf("MuwMix", "Miko", "Shino", "WTTexe", "Yuki/Reze")) {
                assertEquals(name, 1, onAllNodesWithTag("team-$name").fetchSemanticsNodes().size)
            }
            // Let the picture be read, then take the whole page.
            Thread.sleep(500)
            shot("about-credits")
        }

    @Test
    fun everyLinkOpensItsPage() =
        runDesktopComposeUiTest(width = 900, height = 700) {
            page()
            fun open(tag: String) = onNodeWithTag(tag).performScrollTo().performClick()
            open("about-source")
            open("credit-YumaPlayer")
            open("credit-ArchiveTune")
            open("credit-Metrolist")
            open("credit-SimpMusic")
            open("team-MuwMix")
            open("contributor-MomenAhmed05")
            open("about-all-contributors")
            open("about-translators")
            waitForIdle()
            assertEquals(
                listOf(
                    "https://github.com/Riekie3/Yuma-Desktop",
                    "https://github.com/MuwMx/YumaPlayer",
                    "https://github.com/rukamori/ArchiveTune",
                    "https://github.com/MetrolistGroup/Metrolist",
                    "https://github.com/maxrave-dev/SimpMusic",
                    "https://github.com/MuwMx",
                    "https://github.com/MomenAhmed05",
                    "https://github.com/MuwMx/YumaPlayer/graphs/contributors",
                    "https://hosted.weblate.org/engage/yumaplayer/",
                ),
                opened.toList(),
            )
        }

    @Test
    fun theWholeLicenceCanBeReadInTheApp() =
        runDesktopComposeUiTest(width = 900, height = 700) {
            page()
            onNodeWithTag("about-licence").performScrollTo().performClick()
            waitUntil("licence", 10_000) {
                onAllNodes(hasText("GNU GENERAL PUBLIC LICENSE", substring = true)).fetchSemanticsNodes().isNotEmpty()
            }
            shot("about-licence")
            onNodeWithTag("dialog-confirm").performClick()
            waitForIdle()
            assertEquals(0, onAllNodesWithTag("licence-text").fetchSemanticsNodes().size)
        }

    @Test
    fun theFilesInTheAppAreTheRepositorys() {
        // Tests run in desktop/app.
        assertEquals(File("../../LICENSE").readText(), AboutFiles.licence())
        val people = AboutFiles.contributors()
        assertTrue(people.size >= 10)
        assertTrue(people.none { it.name.endsWith("[bot]") })
    }
}

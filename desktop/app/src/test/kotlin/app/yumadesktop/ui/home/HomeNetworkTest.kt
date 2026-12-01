/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.home

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.online.HomeController
import app.yumadesktop.online.YouTubeOnlineApi
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.ui.images.createImageLoader
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.youtube.YouTubeSession
import coil3.EventListener
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO

/** Done check of task 5.3 against the real YouTube Music, signed out. */
@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class HomeNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun homeLoadsRealSections() {
        val loaded = AtomicInteger()
        val counter =
            object : EventListener() {
                override fun onSuccess(
                    request: ImageRequest,
                    result: SuccessResult,
                ) {
                    loaded.incrementAndGet()
                }
            }
        val images = createImageLoader(temp.newFolder("cache")).newBuilder().eventListener(counter).build()
        SingletonImageLoader.setUnsafe(images)
        val saved = TestLibrary(temp.newFolder("library"))
        val home = HomeController(YouTubeOnlineApi(YouTubeSession(saved.settings)), saved.library)
        try {
            runDesktopComposeUiTest(width = 1280, height = 900) {
                setContent { AppContent(ThemeSettings(DarkMode.ON), library = saved.library, home = home) }
                waitUntil("sections", 30_000) { !home.feed.value.loading }
                waitForCovers(loaded)
                val feed = home.feed.value
                println("chips: ${feed.chips.map { it.title }}")
                feed.sections.forEach { println("section '${it.title}': ${it.items.size} items") }
                println("covers loaded: ${loaded.get()}")
                assertTrue("home failed", !feed.failed)
                assertTrue("sections", feed.sections.isNotEmpty())
                assertTrue("cards on screen", onAllNodesWithTag("card").fetchSemanticsNodes().isNotEmpty() ||
                    onAllNodesWithTag("section-song").fetchSemanticsNodes().isNotEmpty())
                File("build/screenshots").mkdirs()
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/screenshots/home-real.png"))

                val before = home.feed.value.sections.size
                if (home.feed.value.continuation != null) {
                    home.loadMore()
                    waitUntil("more", 30_000) { !home.feed.value.loadingMore && home.feed.value.sections.size >= before }
                    println("sections after loading more: $before -> ${home.feed.value.sections.size}")
                }
                home.feed.value.chips.firstOrNull()?.let { chip ->
                    home.select(chip)
                    waitUntil("chip", 30_000) { !home.feed.value.loading }
                    println("chip '${chip.title}': ${home.feed.value.sections.size} sections, failed=${home.feed.value.failed}")
                    assertTrue("chip sections", home.feed.value.sections.isNotEmpty())
                }
            }
        } finally {
            home.close()
            saved.close()
            images.shutdown()
        }
    }

    /** Waits until some covers arrived and no more came for two seconds. */
    private fun ComposeUiTest.waitForCovers(loaded: AtomicInteger) {
        var last = -1
        var since = System.currentTimeMillis()
        waitUntil("covers", 40_000) {
            val now = loaded.get()
            if (now != last) {
                last = now
                since = System.currentTimeMillis()
            }
            now > 0 && System.currentTimeMillis() - since > 2_000
        }
        waitForIdle()
    }
}

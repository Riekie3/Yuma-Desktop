/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.search

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.use
import app.yumadesktop.AppContent
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.images.createImageLoader
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.handleShortcut
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.youtube.YouTubeSession
import coil3.EventListener
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO

/**
 * Done check of task 1.6 against the real YouTube Music: type "Adele", see songs, albums,
 * artists and playlists with covers, scroll. Screenshots go to build/screenshots (rendered
 * off-screen). Run with `gradlew :app:networkTest`.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class, ExperimentalComposeUiApi::class, DelicateCoilApi::class)
class SearchUiNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val loaded = AtomicInteger()
    private val failed = AtomicInteger()

    private val counter =
        object : EventListener() {
            override fun onSuccess(
                request: ImageRequest,
                result: SuccessResult,
            ) {
                loaded.incrementAndGet()
            }

            override fun onError(
                request: ImageRequest,
                result: ErrorResult,
            ) {
                failed.incrementAndGet()
                println("cover failed: ${request.data}: ${result.throwable}")
            }
        }

    @Test
    fun searchesAdeleWithCoversAndScrolls() {
        val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
        val controller = SearchController(YouTubeSearchSource(YouTubeSession(settings)), SearchHistory(settings))
        val images = createImageLoader(temp.newFolder("cache")).newBuilder().eventListener(counter).build()
        SingletonImageLoader.setUnsafe(images)
        val screenshots = File("build/screenshots").apply { mkdirs() }
        val dark = ThemeSettings(DarkMode.ON)
        try {
            runDesktopComposeUiTest(width = 1200, height = 780) {
                val navigator = Navigator()
                setContent { AppContent(dark, navigator, controller) }

                val ctrlF = KeyEvent(key = Key.F, type = KeyEventType.KeyDown, isCtrlPressed = true)
                runOnIdle { handleShortcut(ctrlF, navigator, controller::requestFocus) }
                waitForIdle()
                onNodeWithTag("search-box").performTextInput("Adele")
                waitUntil("suggestions", 20_000) { onAllNodesWithTag("suggestion-row").fetchSemanticsNodes().isNotEmpty() }
                save(screenshots, "search-suggestions")

                var before = loaded.get()
                onNodeWithTag("search-box").performKeyInput { pressKey(Key.Enter) }
                for (tab in SearchTab.entries) {
                    if (tab != SearchTab.SONGS) {
                        before = loaded.get()
                        onNodeWithTag("tab-${tab.name.lowercase()}").performClick()
                    }
                    waitUntil("$tab results", 20_000) {
                        controller.state.value.tab == tab && controller.state.value.current.page != null &&
                            onAllNodesWithTag("result-row").fetchSemanticsNodes().isNotEmpty()
                    }
                    val rows = onAllNodesWithTag("result-row").fetchSemanticsNodes().size
                    waitForCovers(before, atLeast = minOf(rows, 6))
                    val items = controller.state.value.current.page!!.items
                    println("$tab: ${items.size} results, $rows rows on screen, ${loaded.get() - before} covers loaded")
                    assertTrue("$tab covers", loaded.get() - before >= minOf(rows, 6))
                    save(screenshots, "search-${tab.name.lowercase()}")
                }

                // Scrolling to the end of the songs fetches the next page.
                onNodeWithTag("tab-songs").performClick()
                waitForIdle()
                val firstPage = controller.state.value.current.page!!.items.size
                onNodeWithTag("results-list").performScrollToIndex(firstPage - 1)
                waitUntil("next page", 20_000) { controller.state.value.current.page!!.items.size > firstPage }
                println("songs after scrolling to the end: ${controller.state.value.current.page!!.items.size} (was $firstPage)")
            }
            measureScrolling(controller, dark, screenshots)
            println("covers loaded=${loaded.get()} failed=${failed.get()}, memory cache ${images.memoryCache!!.size / 1024} KB")
        } finally {
            controller.close()
            images.shutdown()
            runBlocking { settings.close() }
        }
    }

    /** Waits until at least [atLeast] new covers arrived and no more came for a second. */
    private fun ComposeUiTest.waitForCovers(
        before: Int,
        atLeast: Int,
    ) {
        var last = -1
        var since = System.currentTimeMillis()
        waitUntil("covers", 30_000) {
            val now = loaded.get()
            if (now != last) {
                last = now
                since = System.currentTimeMillis()
            }
            now - before >= atLeast && System.currentTimeMillis() - since > 1_000
        }
        waitForIdle()
    }

    private fun ComposeUiTest.save(
        folder: File,
        name: String,
    ) {
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(folder, "$name.png"))
    }

    /**
     * Turns the mouse wheel over the song list and times every frame. This draws on the CPU
     * without a window, which is slower than the real window's graphics card.
     */
    private fun measureScrolling(
        controller: SearchController,
        theme: ThemeSettings,
        screenshots: File,
    ) {
        val navigator = Navigator()
        navigator.navigate(app.yumadesktop.ui.shell.Screen.Search)
        val itemsBefore = controller.state.value.current.page!!.items.size
        ImageComposeScene(1200, 780) { AppContent(theme, navigator, controller) }.use { scene ->
            var frame = 0L

            fun render(): Long {
                val start = System.nanoTime()
                scene.render(frame++ * FrameNanos).close()
                return System.nanoTime() - start
            }

            fun scroll(
                frames: Int,
                direction: Float,
            ): List<Long> =
                List(frames) { index ->
                    if (index % 4 == 0) {
                        scene.sendPointerEvent(
                            eventType = PointerEventType.Scroll,
                            position = Offset(700f, 450f),
                            scrollDelta = Offset(0f, direction),
                        )
                    }
                    val took = render()
                    // Keep real time, so covers load while scrolling as they would for a user.
                    Thread.sleep(maxOf(0L, (FrameNanos - took) / 1_000_000))
                    took
                }

            repeat(60) {
                render()
                Thread.sleep(16)
            }
            // Warm up the Java compiler before measuring.
            scroll(120, 1f)
            scroll(120, -1f)
            val times = (scroll(240, 1f) + scroll(120, -1f)).sorted()
            val image = scene.render(frame * FrameNanos)
            File(screenshots, "search-scrolled.png").writeBytes(image.encodeToData()!!.bytes)

            fun ms(nanos: Long) = "%.1f".format(nanos / 1e6)
            val slow = times.count { it > FrameNanos }
            println(
                "scroll frames=${times.size} median=${ms(times[times.size / 2])}ms " +
                    "p95=${ms(times[times.size * 95 / 100])}ms max=${ms(times.last())}ms " +
                    "over 16.7ms=$slow",
            )
            println("songs loaded: $itemsBefore -> ${controller.state.value.current.page!!.items.size}")
            assertTrue("median frame must fit 60 fps", times[times.size / 2] < FrameNanos)
        }
    }

    private companion object {
        const val FrameNanos = 16_666_667L
    }
}

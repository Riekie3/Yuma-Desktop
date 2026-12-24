/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.history.DatabaseHistoryStore
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.online.FakeOnlineApi
import app.yumadesktop.online.HomeController
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.DislikedSongIdsKey
import app.yumadesktop.ui.shell.LocalWindowFrame
import app.yumadesktop.ui.shell.ShellState
import app.yumadesktop.ui.shell.WindowArea
import app.yumadesktop.ui.shell.WindowFrame
import app.yumadesktop.ui.theme.ThemeSettings
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import re.muwmix.yuma.innertube.models.BrowseEndpoint
import re.muwmix.yuma.innertube.pages.HomePage
import java.awt.Color
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * The smaller pictures of the README, drawn off screen with made-up songs and covers. They land in
 * build/screenshots/readme; copy them to desktop/screenshots. The large one (home-live.png) is a
 * capture of the owner's running app, not made here.
 */
@OptIn(ExperimentalTestApi::class)
class ReadmeShotsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val songs =
        listOf(
            "Morning Light" to "The Lanterns",
            "Evening Rain" to "Mira Cole",
            "Night Drive" to "Northbound",
            "Paper Boats" to "June Harbor",
            "Slow River" to "Sable Road",
            "Open Window" to "Ivy Lane",
            "Blue Hours" to "Low Tide",
            "Last Train" to "Orchard Club",
        )

    /** A gradient with a circle, its colours taken from [number]. */
    private fun cover(number: Int): String {
        val size = 544
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_RGB)
        val hue = (number * 0.137f + 0.02f) % 1f
        image.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            paint =
                GradientPaint(0f, 0f, Color.getHSBColor(hue, 0.55f, 0.85f), size.toFloat(), size.toFloat(), Color.getHSBColor(hue + 0.17f, 0.7f, 0.45f))
            fillRect(0, 0, size, size)
            paint = Color.getHSBColor(hue + 0.5f, 0.45f, 0.95f)
            fillOval(size * 3 / 16 + (number % 3) * size / 16, size / 4, size / 2, size / 2)
            dispose()
        }
        val file = File(temp.root, "cover$number.png")
        ImageIO.write(image, "png", file)
        return "file:///" + file.absolutePath.replace('\\', '/')
    }

    private fun shot(
        name: String,
        dark: DarkMode,
        queueOpen: Boolean,
    ) {
        val saved = TestLibrary(temp.newFolder(name))
        val engine = FakeEngine()
        val player = PlayerController(FakeStreams(), { engine })
        val api =
            object : FakeOnlineApi() {
                override suspend fun home(
                    params: String?,
                    continuation: String?,
                ) = HomePage(listOf(HomePage.Chip("Relax", BrowseEndpoint("FEmusic_home", "p-relax"), null)), emptyList(), null)
            }
        val home = HomeController(api, saved.library)
        val tracks =
            songs.mapIndexed { index, (title, artist) ->
                savedTrack("s$index", title, artist).copy(thumbnailUrl = cover(index))
            }
        try {
            runBlocking {
                val history = DatabaseHistoryStore(saved.database)
                listOf(6, 5, 7, 1, 3, 4, 2, 0).forEach { history.add(tracks[it], 60_000) }
                saved.settings.set(DislikedSongIdsKey, setOf("s2"))
            }
            runDesktopComposeUiTest(width = 1280, height = 820) {
                setContent {
                    val shell = remember { ShellState().apply { this.queueOpen = queueOpen } }
                    CompositionLocalProvider(LocalWindowFrame provides NoFrame) {
                        WindowArea {
                            AppContent(
                                ThemeSettings(dark),
                                player = player,
                                shell = shell,
                                settings = saved.settings,
                                library = saved.library,
                                home = home,
                            )
                        }
                    }
                }
                player.play(tracks, 0)
                waitUntil("the picks", 10_000) { onAllNodesWithTag("quick-pick").fetchSemanticsNodes().isNotEmpty() }
                // The covers and the colour taken from them arrive on their own time.
                repeat(30) {
                    Thread.sleep(50)
                    waitForIdle()
                }
                val folder = File("build/screenshots/readme").apply { mkdirs() }
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", folder.resolve("$name.png"))
            }
        } finally {
            home.close()
            player.close()
            saved.close()
        }
    }

    @Test
    fun queue() = shot("queue-dark", DarkMode.ON, queueOpen = true)

    @Test
    fun light() = shot("home-light", DarkMode.OFF, queueOpen = false)

    private object NoFrame : WindowFrame {
        override fun minimize() = Unit

        override fun toggleMaximize() = Unit

        override fun close() = Unit

        override fun startMove() = Unit

        override fun startTopResize() = Unit
    }
}

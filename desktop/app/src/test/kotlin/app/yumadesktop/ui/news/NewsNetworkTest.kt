/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.news

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.di.appModules
import app.yumadesktop.news.NewsController
import app.yumadesktop.online.valueOrNull
import app.yumadesktop.platform.AppPaths
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.theme.ThemeSettings
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koin.dsl.koinApplication
import java.io.File
import javax.imageio.ImageIO

/** Done check of task 5.10: the real feed loads and shows the unread dot. */
@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class NewsNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun theRealFeedLoadsWithAnUnreadDot() {
        val paths = AppPaths(temp.newFolder("data")).apply { createDirectories() }
        val app = koinApplication { modules(appModules(paths)) }
        val settings = app.koin.get<SettingsStore>()
        val news = app.koin.get<NewsController>()
        SingletonImageLoader.setUnsafe(app.koin.get<ImageLoader>())
        try {
            runDesktopComposeUiTest(width = 1280, height = 900) {
                val navigator = Navigator()
                setContent { AppContent(ThemeSettings(DarkMode.ON), navigator, news = news) }
                waitUntil("the dot", 30_000) { count("nav-news-badge") == 1 }
                println("news: unread dot shown, ${news.feed.state.value.valueOrNull?.size} announcements")
                screenshot("news-badge-real")
                onNodeWithTag("nav-news").performClick()
                waitUntil("list", 10_000) { count("news-item") > 0 }
                waitUntil("dot gone", 10_000) { count("nav-news-badge") == 0 }
                screenshot("news-list-real")
                onAllNodesWithTag("news-item").onFirst().performClick()
                waitUntil("article", 30_000) { count("news-article") == 1 }
                println("news: article \"${news.feed.state.value.valueOrNull?.first()?.title}\" opened, dot gone")
                screenshot("news-article-real")
            }
        } finally {
            app.close()
            runBlocking { settings.close() }
        }
    }

    private fun ComposeUiTest.count(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    /** Waits a moment first, so that pictures have loaded. */
    private fun ComposeUiTest.screenshot(name: String) {
        val until = System.currentTimeMillis() + 4_000
        waitUntil("pictures", 10_000) { System.currentTimeMillis() > until }
        File("build/screenshots").mkdirs()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/screenshots/$name.png"))
    }
}

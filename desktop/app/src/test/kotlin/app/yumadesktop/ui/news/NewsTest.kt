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
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.news.NewsApi
import app.yumadesktop.news.NewsController
import app.yumadesktop.news.NewsItem
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.ZoneOffset
import java.util.Locale
import javax.imageio.ImageIO

/** Task 5.10 offline: the announcements, their unread dot and the text of one. */
@OptIn(ExperimentalTestApi::class)
class NewsTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Volatile
    private var offline = false

    private val api =
        object : NewsApi {
            override suspend fun items(): List<NewsItem> {
                if (offline) throw IOException("offline")
                return listOf(
                    NewsItem(id = "old.md", title = "Older note", author = "Someone", timestamp = 1_700_000_000),
                    NewsItem(id = "new.md", title = "Fresh update", description = "What changed", important = true, author = "Maker", timestamp = 1_790_000_000),
                )
            }

            override suspend fun content(id: String) = "# Heading of $id\n\nSome **bold** words.\n\n* First point\n* A [link](https://example.com)"
        }
    private val settings by lazy { SettingsStore(File(temp.root, "settings.preferences_pb")) }
    private val news by lazy { NewsController(api, settings) }
    private val navigator = Navigator()

    @After
    fun tearDown() {
        news.close()
        runBlocking { settings.close() }
    }

    private fun window(block: ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = 1200, height = 800) {
            setContent { AppContent(ThemeSettings(DarkMode.ON), navigator, news = news) }
            block()
        }

    private fun ComposeUiTest.count(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun ComposeUiTest.waitFor(
        tag: String,
        number: Int = 1,
    ) = waitUntil("$number of $tag", 5_000) { count(tag) == number }

    private fun ComposeUiTest.screenshot(name: String) {
        File("build/screenshots").mkdirs()
        waitForIdle()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/screenshots/$name.png"))
    }

    @Test
    fun aDotShowsUntilTheListHasBeenSeen() {
        window {
            waitFor("nav-news-badge")
            screenshot("news-badge")
            onNodeWithTag("nav-news").performClick()
            waitFor("news-item", 2)
            waitFor("nav-news-badge", 0)
            screenshot("news-list-fake")
            // Newest first.
            val tops = onAllNodesWithTag("news-item").fetchSemanticsNodes().map { it.boundsInRoot.top }
            assertTrue(tops[0] < tops[1])
            onNodeWithTag("news-search").performTextInput("older")
            waitFor("news-item", 1)
            onNodeWithTag("news-search").performTextReplacement("nothing like it")
            waitFor("news-no-results")
            onNodeWithTag("news-search").performTextReplacement("")
            waitFor("news-item", 2)

            onAllNodesWithTag("news-item").onFirst().performClick()
            waitFor("news-article")
            assertEquals(Screen.NewsArticle("new.md", "Fresh update"), navigator.current)
            waitUntil("text", 5_000) { onAllNodesWithText("Heading of new.md").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Some bold words.").assertExists()
            onNodeWithText("First point").assertExists()
            screenshot("news-article-fake")
        }
        // Seen once, it stays seen when the app starts again.
        val again = NewsController(api, settings)
        runBlocking {
            again.feed.state.let { state -> while (state.value !is app.yumadesktop.online.Load.Ready) kotlinx.coroutines.delay(10) }
            assertEquals(false, again.unread.first())
        }
        again.close()
    }

    @Test
    fun offlineThereIsNoDotAndARetry() {
        offline = true
        navigator.navigate(Screen.News)
        window {
            waitFor("news-failed")
            waitFor("nav-news-badge", 0)
            offline = false
            onNodeWithTag("news-retry").performClick()
            waitFor("news-item", 2)
        }
    }

    @Test
    fun markdownBecomesBlocksAndOnlyWebLinks() {
        val blocks = markdownBlocks("# Title\r\n\r\nOne\nline.\n\n1. first\n- second\n\n![pic](https://a/b.png)\n---\n```\ncode **kept**\n```")
        assertEquals(
            listOf(
                MarkdownBlock.Heading(1, "Title"),
                MarkdownBlock.Paragraph("One line."),
                MarkdownBlock.ListItem("1.", "first"),
                MarkdownBlock.ListItem("•", "second"),
                MarkdownBlock.Picture("https://a/b.png", "pic"),
                MarkdownBlock.Rule,
                MarkdownBlock.Code("code **kept**"),
            ),
            blocks,
        )
        val text =
            inlineMarkdown(
                "**bold** *it* `x` [site](https://s.example) [file](file:///c) see https://b.example/p. snake_case_name",
                androidx.compose.ui.text.SpanStyle(),
            )
        assertEquals("bold it x site file see https://b.example/p. snake_case_name", text.text)
        val links =
            text.getLinkAnnotations(0, text.length).map { (it.item as androidx.compose.ui.text.LinkAnnotation.Url).url }
        assertEquals(listOf("https://s.example", "https://b.example/p"), links)
    }

    @Test
    fun theFeedGivesOnePictureOrSeveral() {
        val json = Json { ignoreUnknownKeys = true }
        val items =
            json.decodeFromString<List<NewsItem>>(
                """[{"Title":"a","Author":"b","ImageURL":"https://one"},{"Title":"c","Author":"d","ImageURL":["x",""],"Date":5},
                    {"Title":"e","Author":"f","ImageURL":null}]""",
            )
        assertEquals(listOf(listOf("https://one"), listOf("x"), emptyList()), items.map { it.imageUrls })
        assertEquals("Nov 14, 2023", newsDate(1_700_000_000, ZoneOffset.UTC, Locale.US))
    }
}

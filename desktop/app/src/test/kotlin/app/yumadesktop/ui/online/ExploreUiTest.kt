/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.online

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.library.ContentFilter
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.online.FakeOnlineApi
import app.yumadesktop.online.OnlinePages
import app.yumadesktop.online.fakeAlbum
import app.yumadesktop.online.fakeSong
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.ui.items.Online
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.pages.ChartsPage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO

/** Task 5.9 offline: Explore, new releases, charts and a mood's page. */
@OptIn(ExperimentalTestApi::class)
class ExploreUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val navigator = Navigator()
    private val api = FakeOnlineApi()
    private val pages = OnlinePages()

    @After
    fun tearDown() {
        pages.close()
        player.close()
        saved.close()
    }

    private fun window(block: ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = 1200, height = 900) {
            navigator.navigate(Screen.Explore)
            setContent {
                AppContent(ThemeSettings(DarkMode.ON), navigator, player = player, library = saved.library, online = Online(api, pages))
            }
            block()
        }

    private fun ComposeUiTest.count(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().size

    private fun ComposeUiTest.waitFor(
        tag: String,
        number: Int = 1,
    ) = waitUntil("$number of $tag", 5_000) { count(tag) == number }

    private fun ComposeUiTest.waitForText(text: String) =
        waitUntil(text, 5_000) { onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.click(tag: String) {
        waitUntil(tag, 5_000) { count(tag) > 0 }
        onNodeWithTag(tag).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.screenshot(name: String) {
        File("build/screenshots").mkdirs()
        waitForIdle()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/screenshots/$name.png"))
    }

    @Test
    fun exploreShowsMoodsAndAMoodOpensItsRows() =
        window {
            waitFor("mood-button", 3)
            onNodeWithText("Moods & moments").assertExists()
            onNodeWithText("Genres").assertExists()
            screenshot("explore-fake")
            onAllNodesWithTag("mood-button").onFirst().performClick()
            waitFor("browse-list")
            assertEquals(Screen.Browse("FEmusic_moods_and_genres_category", "p-chill", "Chill"), navigator.current)
            waitForText("Chill playlists")
            waitForText("Calm evening")
            onNode(hasTestTag("row-song") and hasText("Calm 2")).performClick()
            waitUntil("playing", 5_000) { engine.loads.lastOrNull()?.id == "c1" }
        }

    @Test
    fun newReleasesFilterByKind() =
        window {
            click("explore-new-releases")
            waitFor("new-releases-grid")
            waitFor("card", 3)
            // No EP among them, so no tab for it.
            waitFor("release-tab-ep", 0)
            waitFor("release-tab-eps", 0)
            click("release-tab-singles")
            waitFor("card", 2)
            click("release-tab-albums")
            waitFor("card", 1)
            onNodeWithText("Fresh album").assertExists()
            click("release-tab-all")
            waitFor("card", 3)
            screenshot("new-releases-fake")
            runOnIdle { navigator.back() }
            waitFor("mood-button", 3)
        }

    @Test
    fun chartsPlaySongsAndReadFurther() =
        window {
            click("explore-charts")
            waitFor("charts-list")
            waitForText("Trending")
            // The second part is read once the end of the first is on screen.
            waitUntil("more charts", 5_000) { "charts charts-2" in api.calls }
            screenshot("charts-fake")
            onNode(hasTestTag("row-song") and hasText("Trend 3")).performClick()
            waitUntil("playing", 5_000) { engine.loads.lastOrNull()?.id == "t2" }
        }

    @Test
    fun offlinePagesOfferRetryAndKeepTheButtons() {
        api.offline = true
        window {
            waitFor("page-failed")
            waitFor("explore-charts")
            api.offline = false
            click("page-retry")
            waitFor("mood-button", 3)
        }
    }

    @Test
    fun videosComeLastAndEmptyRowsAreLeftOut() {
        val page =
            ChartsPage(
                listOf(
                    ChartsPage.ChartSection("Top music videos", listOf(fakeSong("v")), ChartsPage.ChartType.TOP),
                    ChartsPage.ChartSection("Gone", listOf(fakeSong("x", explicit = true)), ChartsPage.ChartType.TOP),
                    ChartsPage.ChartSection("", listOf(fakeSong("s")), ChartsPage.ChartType.TRENDING),
                ),
                null,
            )
        val rows = chartRows(page, ContentFilter(hideExplicit = true), "Charts")
        assertEquals(listOf("Charts", "Top music videos"), rows.map { it.title })
        assertTrue(rows.last().asCards)
    }

    @Test
    fun newReleasesOfKnownArtistsComeFirst() {
        fun album(
            id: String,
            artistId: String,
        ) = fakeAlbum(id).copy(artists = listOf(Artist(artistId, artistId)))
        val albums = listOf(album("a", "UCnobody"), album("b", "UCsecond"), album("c", "UCfollowed"), album("d", "UCfirst"))
        val order =
            newReleasesInOrder(
                albums,
                listOf(knownArtist("UCfirst"), knownArtist("UCsecond"), knownArtist("UCfollowed", followed = true)),
            )
        assertEquals(listOf("MPREc", "MPREd", "MPREb", "MPREa"), order.map { it.id })
    }

    private fun knownArtist(
        id: String,
        followed: Boolean = false,
    ) = app.yumadesktop.data.db.entities.Artist(
        artist =
            app.yumadesktop.data.db.entities.ArtistEntity(
                id = id,
                name = id,
                bookmarkedAt = if (followed) java.time.LocalDateTime.of(2026, 1, 1, 0, 0) else null,
            ),
        songCount = 1,
    )
}

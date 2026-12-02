/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.stats

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.data.db.entities.Event
import app.yumadesktop.history.DatabaseHistoryStore
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.stats.StatOption
import app.yumadesktop.stats.StatsController
import app.yumadesktop.stats.listenedTime
import app.yumadesktop.stats.stepsBackTo
import app.yumadesktop.stats.timeSpan
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime
import javax.imageio.ImageIO

/** Done check of task 5.11: the statistics and the year's recap, from the local history. */
@OptIn(ExperimentalTestApi::class)
class StatsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val navigator = Navigator()

    @After
    fun tearDown() {
        player.close()
        saved.close()
    }

    /** Heard "Favourite" three times, "Second" once, and once something two years ago. */
    private fun seed() =
        runBlocking {
            val store = DatabaseHistoryStore(saved.database)
            val favourite = savedTrack("fav", "Favourite", "Top Band")
            repeat(3) { store.add(favourite, 180_000) }
            store.add(savedTrack("second", "Second", "Other Band"), 60_000)
            old(savedTrack("old", "Long ago", "Old Band"), LocalDateTime.now().minusYears(2).withHour(14).withMinute(30), 120_000)
        }

    private suspend fun old(
        track: Track,
        at: LocalDateTime,
        playedMs: Long,
    ) {
        // Saved through the history first, then moved back in time.
        val store = DatabaseHistoryStore(saved.database)
        val id = store.add(track, 1)!!
        saved.database.delete(Event(id = id, songId = track.id, timestamp = LocalDateTime.now(), playTime = 1))
        saved.database.insert(Event(songId = track.id, timestamp = at, playTime = playedMs))
    }

    private fun window(block: ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = 1200, height = 1000) {
            navigator.navigate(Screen.Stats)
            setContent { AppContent(ThemeSettings(DarkMode.ON), navigator, player = player, library = saved.library) }
            block()
        }

    private fun ComposeUiTest.count(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun ComposeUiTest.shows(
        tag: String,
        text: String,
    ) = waitUntil("$tag $text", 5_000) {
        onAllNodes(hasTestTag(tag) and hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun ComposeUiTest.click(tag: String) {
        waitUntil(tag, 5_000) { count(tag) > 0 }
        onNodeWithTag(tag).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.scrollTo(
        list: String,
        tag: String,
    ) {
        onNodeWithTag(list).performScrollToNode(hasTestTag(tag))
        waitForIdle()
    }

    private fun ComposeUiTest.screenshot(name: String) {
        File("build/screenshots").mkdirs()
        waitForIdle()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/screenshots/$name.png"))
    }

    @Test
    fun topSongsAndArtistsComeFromTheHistory() {
        seed()
        window {
            // The last week: four plays of two songs.
            shows("stats-plays", "4")
            shows("stats-songs", "2")
            shows("stats-artists", "2")
            shows("stats-time", "10:00")
            shows("stats-favourite-song", "Favourite")
            shows("stats-favourite-artist", "Top Band")
            screenshot("stats-top")
            scrollTo("stats-list", "artists-title")
            shows("stats-song", "Favourite")
            assertEquals(2, count("stats-song"))
            screenshot("stats-lists")
            onAllNodesWithTag("stats-artist").onFirst().performClick()
            waitForIdle()
            assertEquals(Screen.Artist("UCTop Band", "Top Band"), navigator.current)
            runOnIdle { navigator.back() }

            // All time: the old play counts too.
            scrollTo("stats-list", "stats-span-5")
            click("stats-span-5")
            shows("stats-plays", "5")
            shows("stats-songs", "3")

            // This week by weeks.
            click("stats-option-weeks")
            shows("stats-plays", "4")
            click("stats-span-1")
            waitUntil("nothing that week", 5_000) { count("empty-list") == 1 }
        }
    }

    @Test
    fun withoutHistoryItSaysSo() =
        window {
            waitUntil("empty", 5_000) { count("empty-list") == 1 }
            click("stats-year-in-music")
            waitUntil("Year in Music opens", 5_000) { navigator.current == Screen.YearInMusic }
            assertEquals(Screen.YearInMusic, navigator.current)
            waitUntil("empty year", 5_000) { count("empty-list") == 1 }
        }

    @Test
    fun theYearHasItsRecap() {
        seed()
        window {
            click("stats-year-in-music")
            waitUntil("recap", 5_000) { count("year-intro") == 1 }
            shows("year-plays", "4")
            shows("year-minutes", "10")
            screenshot("year-top")
            scrollTo("year-list", "year-songs")
            screenshot("year-songs")
            click("year-play")
            waitUntil("playing", 5_000) { engine.loads.lastOrNull()?.id == "fav" }
            scrollTo("year-list", "year-artists")
            val twoYearsAgo = LocalDateTime.now().year - 2
            scrollTo("year-list", "year-$twoYearsAgo")
            click("year-$twoYearsAgo")
            shows("year-plays", "1")
        }
    }

    @Test
    fun hoursAreTheClockOfThePlay() {
        runBlocking {
            old(savedTrack("afternoon"), LocalDateTime.now().minusDays(1).withHour(14).withMinute(5), 90_000)
        }
        val stats = runBlocking { StatsController(saved.database).stats(timeSpan(StatOption.CONTINUOUS, 0)).first() }
        assertEquals(listOf(14), stats.byHour.indices.filter { stats.byHour[it] > 0 })
        val day = LocalDateTime.now().minusDays(1).dayOfWeek.value % 7
        assertEquals(listOf(day), stats.byDay.indices.filter { stats.byDay[it] > 0 })
    }

    @Test
    fun spansAndTimes() {
        val now = LocalDateTime.of(2026, 3, 15, 10, 0)

        fun at(
            year: Int,
            month: Int,
            day: Int,
        ) = LocalDateTime.of(year, month, day, 0, 0).atZone(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(at(2026, 3, 9) to at(2026, 3, 16), timeSpan(StatOption.WEEKS, 0, now).let { it.from to it.to })
        assertEquals(at(2026, 2, 1) to at(2026, 3, 1), timeSpan(StatOption.MONTHS, 1, now).let { it.from to it.to })
        assertEquals(at(2025, 1, 1) to at(2026, 1, 1), timeSpan(StatOption.YEARS, 1, now).let { it.from to it.to })
        assertEquals(3, stepsBackTo(StatOption.MONTHS, LocalDateTime.of(2026, 1, 20, 9, 0), now))
        assertEquals(1, stepsBackTo(StatOption.YEARS, LocalDateTime.of(2026, 1, 20, 9, 0), now))
        assertEquals("9 Mar – 15 Mar", datesName(StatOption.WEEKS, 0, now).replace(".", ""))
        assertEquals("0:05", listenedTime(5_000))
        assertEquals("1h 1m 1s", listenedTime(3_661_000))
        assertEquals("1d 0h 0m 1s", listenedTime(86_401_000))
    }
}

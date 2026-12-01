/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.lyrics

import app.yumadesktop.data.db.entities.LyricsEntity.Companion.LYRICS_NOT_FOUND
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.SavedQueue
import app.yumadesktop.player.testTracks
import app.yumadesktop.player.waitFor
import app.yumadesktop.settings.LowDataModeKey
import app.yumadesktop.settings.PreloadQueueLyricsEnabledKey
import app.yumadesktop.settings.QueueLyricsPreloadCountKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList

/** Task 6.3: the lyrics of the next songs are fetched ahead of time. */
class LyricsPreloaderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val asked = CopyOnWriteArrayList<String>()

    @Volatile
    private var answer = "[00:01.00]Words"

    private val lyrics by lazy {
        LyricsController(saved.database, { song, _ ->
            asked += song.id
            answer
        })
    }
    private var preloader: LyricsPreloader? = null

    private fun start(settle: Long = 0) {
        preloader = LyricsPreloader(player, saved.settings, lyrics, settleMillis = settle)
    }

    @After
    fun tearDown() {
        preloader?.close()
        lyrics.close()
        player.close()
        saved.close()
    }

    /** Waits for [ids] to be asked about, then a moment more for anything that should not come. */
    private fun assertAsked(vararg ids: String) {
        waitFor("asked about ${ids.toList()}") { asked.size >= ids.size }
        Thread.sleep(300)
        assertEquals(ids.toList(), asked.toList())
    }

    private fun assertNothingAsked() {
        Thread.sleep(500)
        assertEquals(emptyList<String>(), asked.toList())
    }

    @Test
    fun theNextThreeSongsAreFetchedAndAreThereAtOnce() {
        start()
        player.play(testTracks("abcdef"), 0)
        assertAsked("b", "c", "d")

        player.next()
        // Ready, not loading.
        assertTrue(lyrics.lyrics(testTracks("b").single()).value is SongLyrics.Found)
        assertAsked("b", "c", "d", "e")
    }

    @Test
    fun theyAreSavedForTheNextRun() =
        runBlocking {
            start()
            player.play(testTracks("ab"), 0)
            assertAsked("b")
            withTimeout(10_000) { saved.database.lyrics("b").first { it != null } }
            Unit
        }

    @Test
    fun theNumberCanBeChosen() {
        runBlocking { saved.settings.set(QueueLyricsPreloadCountKey, 1) }
        start()
        player.play(testTracks("abcd"), 0)
        assertAsked("b")
        runBlocking { saved.settings.set(QueueLyricsPreloadCountKey, 3) }
        assertAsked("b", "c", "d")
    }

    @Test
    fun switchedOffNothingIsFetched() {
        runBlocking { saved.settings.set(PreloadQueueLyricsEnabledKey, false) }
        start()
        player.play(testTracks("abcd"), 0)
        assertNothingAsked()
    }

    @Test
    fun lowDataModeFetchesNothingAhead() {
        runBlocking { saved.settings.set(LowDataModeKey, true) }
        start()
        player.play(testTracks("abcd"), 0)
        assertNothingAsked()
    }

    @Test
    fun theQueueBroughtBackAtTheStartAsksNothingUntilItPlays() {
        start()
        assertTrue(player.restore(SavedQueue(testTracks("abc"), currentIndex = 0)))
        assertNothingAsked()
        player.togglePlayPause()
        assertAsked("b", "c")
    }

    @Test
    fun skippingThroughAsksOnlyAboutWhereItStops() {
        start(settle = 1_000)
        player.play(testTracks("abcdefg"), 0)
        waitFor("playing") { engine.loads.size == 1 }
        repeat(3) { player.next() }
        assertAsked("e", "f", "g")
    }

    @Test
    fun findingNothingAheadIsAskedAgainWhenTheSongPlays() =
        runBlocking {
            answer = LYRICS_NOT_FOUND
            start()
            player.play(testTracks("ab"), 0)
            assertAsked("b")
            answer = "[00:01.00]There after all"
            val shown = withTimeout(10_000) { lyrics.lyrics(testTracks("b").single()).first { it != SongLyrics.Loading } }
            assertTrue(shown is SongLyrics.Found)
            assertEquals(listOf("b", "b"), asked.toList())
        }
}

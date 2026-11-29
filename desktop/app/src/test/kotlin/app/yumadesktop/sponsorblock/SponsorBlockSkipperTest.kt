/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.sponsorblock

import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.testTracks
import app.yumadesktop.player.waitFor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/** Task 2.8: when the playing song is jumped forward. */
class SponsorBlockSkipperTest {
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val settings = MutableStateFlow(SponsorBlockSettings.Default)
    private val clock = AtomicLong(100_000)
    private val notices = Notices()
    private val shown = CopyOnWriteArrayList<Notice>()
    private val listening =
        CoroutineScope(Dispatchers.Unconfined).apply {
            launch(start = CoroutineStart.UNDISPATCHED) { notices.messages.collect { shown += it } }
        }
    private val looked = CopyOnWriteArrayList<String>()
    private val skipper =
        SponsorBlockSkipper(
            player,
            lookup = { id, _ ->
                looked += id
                if (id == "a") listOf(SponsorBlockSegment(10_000, 20_000), SponsorBlockSegment(60_000, 70_000)) else emptyList()
            },
            settings = settings,
            notices = notices,
            now = clock::get,
        )

    @After
    fun tearDown() {
        skipper.close()
        listening.cancel()
        player.close()
    }

    private fun start() {
        player.play(testTracks("ab"))
        waitFor("playing") { player.state.value.status == PlaybackStatus.PLAYING }
        waitFor("watching") { "a" in looked && skipper.watching == "a" }
    }

    /** The song plays on to [ms]; waits until the controller has seen it. */
    private fun reach(ms: Long) {
        engine.positionMs.value = ms
        waitFor("position $ms") { player.positionMs.value == ms || engine.positionMs.value != ms }
    }

    private fun settle() = Thread.sleep(150)

    @Test
    fun jumpsOverEachMarkedPartOnce() {
        start()
        reach(5_000)
        settle()
        assertEquals(emptyList<Long>(), engine.seeks.toList())
        reach(10_200)
        waitFor("first skip") { engine.seeks.toList() == listOf(20_000L) }
        // A late report from before the jump does not skip again.
        reach(10_400)
        settle()
        assertEquals(listOf(20_000L), engine.seeks.toList())
        reach(60_000)
        waitFor("second skip") { engine.seeks.toList() == listOf(20_000L, 70_000L) }
        waitFor("two messages") { shown.size == 2 }
        assertEquals(Notice.SkippedPart(nonMusicOnly = true), shown.first())
    }

    @Test
    fun waitsAfterTheUserMovesIntoAPart() {
        start()
        player.seekTo(12_000)
        settle()
        reach(12_300)
        settle()
        assertEquals("left alone at first", listOf(12_000L), engine.seeks.toList())
        clock.addAndGet(SponsorBlockSkipper.AFTER_USER_SEEK_MS + 1)
        reach(13_900)
        waitFor("skipped after the pause") { engine.seeks.toList() == listOf(12_000L, 20_000L) }
    }

    @Test
    fun nothingHappensWhilePausedOrSwitchedOff() {
        start()
        player.pause()
        waitFor("paused") { player.state.value.status == PlaybackStatus.PAUSED }
        reach(15_000)
        settle()
        assertEquals(emptyList<Long>(), engine.seeks.toList())
        settings.value = SponsorBlockSettings.Default.copy(enabled = false)
        settle()
        player.resume()
        reach(15_500)
        settle()
        assertEquals(emptyList<Long>(), engine.seeks.toList())
        // Switched on again, it applies to the song already playing.
        settings.value = SponsorBlockSettings.Default
        waitFor("skipped") { engine.seeks.toList() == listOf(20_000L) }
    }

    @Test
    fun aSongStartedAgainIsSkippedAgain() {
        start()
        reach(10_000)
        waitFor("skip") { engine.seeks.size == 1 }
        player.queue.cycleRepeat()
        player.queue.cycleRepeat() // repeat one
        engine.finish()
        waitFor("started again") { engine.loads.size == 2 && player.state.value.status == PlaybackStatus.PLAYING }
        reach(10_100)
        waitFor("skip again") { engine.seeks.toList() == listOf(20_000L, 20_000L) }
    }

    @Test
    fun aPartIsNeverSkippedInAnotherSong() {
        start()
        player.next()
        waitFor("b") { engine.loads.lastOrNull()?.id == "b" }
        reach(15_000)
        settle()
        assertEquals(emptyList<Long>(), engine.seeks.toList())
        assertEquals(false, player.skipPart("a", 10_000, 20_000))
    }
}

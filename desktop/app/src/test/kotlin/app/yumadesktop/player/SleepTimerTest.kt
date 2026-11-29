/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicLong

/** Task 2.9: the sleep timer and playback speed, with a pretend player and clock. */
class SleepTimerTest {
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val clock = AtomicLong(1_000_000)
    private val timer = SleepTimer(player, now = clock::get)

    @After
    fun tearDown() {
        timer.close()
        player.close()
    }

    private fun start() {
        player.play(testTracks("ab"))
        waitFor("playing") { player.state.value.status == PlaybackStatus.PLAYING }
        player.setVolume(0.8f)
    }

    private fun volumeBecomes(value: Float) = waitFor("volume $value") { kotlin.math.abs(engine.volume.value - value) < 0.001f }

    @Test
    fun countsDownFadesAndPauses() {
        start()
        timer.start(1)
        waitFor("counting") { timer.state.value is SleepState.Counting }
        clock.addAndGet(49_000)
        waitFor("11 s left") { (timer.state.value as? SleepState.Counting)?.remainingMs == 11_000L }
        volumeBecomes(0.8f)
        clock.addAndGet(6_000) // 5 s left: half as loud
        volumeBecomes(0.4f)
        assertEquals("the chosen volume is untouched", 0.8f, player.volume.value)
        clock.addAndGet(5_000)
        waitFor("paused") { player.state.value.status == PlaybackStatus.PAUSED }
        waitFor("off") { timer.state.value == SleepState.Off }
        volumeBecomes(0.8f)
    }

    @Test
    fun turningItOffMidFadeBringsTheSoundBack() {
        start()
        timer.start(15)
        waitFor("counting") { timer.state.value is SleepState.Counting }
        clock.addAndGet(15 * 60_000L - 2_000)
        volumeBecomes(0.16f)
        timer.cancel()
        volumeBecomes(0.8f)
        Thread.sleep(250)
        assertEquals(PlaybackStatus.PLAYING, player.state.value.status)
        assertEquals(SleepState.Off, timer.state.value)
    }

    @Test
    fun endOfSongFadesThenLoadsTheNextSongPaused() {
        start()
        engine.durationMs.value = 200_000
        timer.stopAtEndOfSong()
        waitFor("armed") { timer.state.value == SleepState.EndOfSong }
        engine.positionMs.value = 197_500
        volumeBecomes(0.2f)
        engine.positionMs.value = 100_000 // the user goes back
        volumeBecomes(0.8f)
        engine.finish()
        waitFor("next, paused") { engine.loads.lastOrNull()?.id == "b" }
        assertEquals(false, engine.loads.last().playWhenReady)
        waitFor("off") { timer.state.value == SleepState.Off }
        volumeBecomes(0.8f)
        assertTrue(!player.state.value.showsPause)
    }

    @Test
    fun aCancelledEndOfSongDoesNotPause() {
        start()
        timer.stopAtEndOfSong()
        waitFor("armed") { timer.state.value == SleepState.EndOfSong }
        timer.cancel()
        waitFor("off") { timer.state.value == SleepState.Off }
        engine.finish()
        waitFor("next") { engine.loads.lastOrNull()?.id == "b" }
        assertEquals(true, engine.loads.last().playWhenReady)
    }

    @Test
    fun speedStaysBetweenHalfAndDoubleAndReachesTheEngine() {
        player.setSpeed(1.5f) // before anything plays
        start()
        assertEquals(1.5f, engine.speed.value)
        player.setSpeed(5f)
        assertEquals(2f, engine.speed.value)
        player.setSpeed(0.1f)
        assertEquals(0.5f, player.speed.value)
    }
}

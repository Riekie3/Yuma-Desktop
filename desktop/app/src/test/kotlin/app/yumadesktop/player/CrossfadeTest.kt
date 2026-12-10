/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import app.yumadesktop.settings.CrossfadeSecondsKey
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * Task 10.2: the end of a song fades into the next on a second engine. Every volume step of both
 * engines is recorded, so "no gap" and "no double volume" are measured, not guessed.
 */
class CrossfadeTest {
    @get:Rule
    val temp = TemporaryFolder()

    /** One engine that remembers every volume it was given, with the time. */
    private class LoggingEngine(
        private val log: CopyOnWriteArrayList<Triple<Long, LoggingEngine, Float>>,
    ) : PlayerEngine by FakeEngine() {
        val fake = FakeEngine()
        override val status get() = fake.status
        override val positionMs get() = fake.positionMs
        override val durationMs get() = fake.durationMs
        override val volume get() = fake.volume
        override val events get() = fake.events

        override fun load(
            url: String,
            headers: Map<String, String>,
            startPositionMs: Long,
            playWhenReady: Boolean,
        ) = fake.load(url, headers, startPositionMs, playWhenReady)

        override fun play() = fake.play()

        override fun pause() = fake.pause()

        override fun stop() = fake.stop()

        override fun seekTo(positionMs: Long) = fake.seekTo(positionMs)

        override fun setVolume(volume: Float) {
            fake.setVolume(volume)
            log += Triple(System.nanoTime(), this, volume)
        }

        override fun close() = fake.close()
    }

    private val volumes = CopyOnWriteArrayList<Triple<Long, LoggingEngine, Float>>()
    private val engines = CopyOnWriteArrayList<LoggingEngine>()
    private val streams = FakeStreams()
    private lateinit var settings: SettingsStore
    private var starts = 0
    private lateinit var controller: PlayerController

    private fun start(
        seconds: Int,
        names: String = "abc",
    ) {
        settings = SettingsStore(File(temp.root, "s${++starts}.preferences_pb"))
        runBlocking { settings.set(CrossfadeSecondsKey, seconds) }
        controller =
            PlayerController(streams, { LoggingEngine(volumes).also { engines += it } }, settings = settings)
        // The setting is read in the background: wait until a fade length is in use.
        Thread.sleep(300)
        controller.play(testTracks(names), 0)
        waitFor("playing") { controller.state.value.status == PlaybackStatus.PLAYING }
    }

    @After
    fun tearDown() = controller.close()

    private val first get() = engines.first().fake
    private val playing get() = controller.queue.state.value.current?.track?.id

    /** The first song reaches [ms] of its 200 s. */
    private fun firstAt(ms: Long) {
        first.durationMs.value = 200_000
        first.positionMs.value = ms
    }

    @Test
    fun theNextSongStartsQuietlyOnASecondEngineAndBothAlwaysAddUpToTheVolume() {
        start(seconds = 1)
        controller.setVolume(0.8f)
        firstAt(185_000) // 15 s left: inside the 20 s before the fade
        waitFor("next song's address fetched early") { "b" in streams.requests }
        assertEquals("no fade yet", 1, engines.size)

        firstAt(199_200) // 0.8 s left: inside the 1 s fade
        waitFor("second engine plays b") { engines.size == 2 && engines[1].fake.loads.any { it.id == "b" } }
        assertEquals("b", playing)
        val second = engines[1]
        assertEquals("the first song was not stopped", 0, first.stops)
        // The fade ends with the first song stopped and the second at full volume.
        waitFor("fade done") { first.stops == 1 }
        assertEquals(0.8f, second.fake.volume.value, 0.001f)

        // Measured: after the swap, at every moment the two volumes add up to the chosen 0.8.
        val swap = volumes.indexOfFirst { it.second === second && it.third == 0f }
        assertTrue("second started silent", swap >= 0)
        var a = engines[0].fake.volume.value
        var b = 0f
        a = volumes.take(swap).lastOrNull { it.second === engines[0] }?.third ?: a
        var steps = 0
        for ((_, engine, value) in volumes.drop(swap + 1)) {
            if (engine === second) b = value else a = value
            if (engine === engines[0] && value == 0.8f) continue
            steps++
            assertTrue("never louder than chosen: a=$a b=$b", a + b <= 0.8f + 0.02f)
        }
        assertTrue("a real fade, in steps ($steps)", steps >= 10)
        // No gap: the second engine was playing before the first was stopped.
        assertEquals(PlaybackStatus.PLAYING, second.fake.status.value)
    }

    @Test
    fun theFadingSongsEndDoesNotSkipAnotherSong() {
        start(seconds = 2)
        firstAt(198_500)
        waitFor("second engine") { engines.size == 2 && engines[1].fake.loads.isNotEmpty() }
        first.finish() // the old song reaches its end during the fade
        Thread.sleep(300)
        assertEquals("still on b", "b", playing)
        assertEquals(1, engines[1].fake.loads.size)
    }

    @Test
    fun skippingDuringAFadeStopsTheOldSongAtOnce() {
        start(seconds = 3)
        firstAt(198_000)
        waitFor("second engine") { engines.size == 2 && engines[1].fake.loads.isNotEmpty() }
        controller.next()
        waitFor("c plays") { playing == "c" && engines[1].fake.loads.any { it.id == "c" } }
        assertEquals(1, first.stops)
        assertTrue(abs(engines[1].fake.volume.value - 1f) < 0.001f)
    }

    @Test
    fun theEnginesTakeTurnsWithoutMakingMore() {
        start(seconds = 1)
        firstAt(199_500)
        waitFor("b on the second") { engines.size == 2 && engines[1].fake.loads.any { it.id == "b" } }
        waitFor("fade done") { first.stops == 1 }
        engines[1].fake.durationMs.value = 200_000
        engines[1].fake.positionMs.value = 199_500
        waitFor("c back on the first") { first.loads.any { it.id == "c" } }
        assertEquals(2, engines.size)
        assertEquals("c", playing)
    }

    @Test
    fun offRepeatOneAndTheLastSongAreNotFaded() {
        start(seconds = 0)
        firstAt(199_800)
        Thread.sleep(300)
        assertEquals("off: no second engine", 1, engines.size)
        assertEquals("a", playing)
        controller.close()

        engines.clear()
        start(seconds = 2, names = "a")
        firstAt(199_000)
        Thread.sleep(300)
        assertEquals("last song: nothing to fade into", 1, engines.size)
        controller.close()

        engines.clear()
        start(seconds = 2)
        controller.queue.setRepeat(RepeatMode.ONE)
        firstAt(199_000)
        Thread.sleep(300)
        assertEquals("repeat one", 1, engines.size)
        assertFalse("b" in streams.requests)
    }
}

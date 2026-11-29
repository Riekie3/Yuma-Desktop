/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress

/**
 * Plays a 3-second generated tone through libmpv with the silent audio output, so nothing is
 * heard and no sound card is needed (works on CI). Done check of task 2.1.
 */
class MpvPlayerEngineTest {
    private lateinit var engine: MpvPlayerEngine
    private val tone: File = File(javaClass.getResource("/player/tone-3s.wav")!!.toURI())

    @Before
    fun setUp() {
        engine = MpvPlayerEngine.create(audioOutput = "null")
    }

    @After
    fun tearDown() {
        engine.close()
    }

    /** Collects events from before [block] starts, so none are missed. */
    private fun withEvents(block: suspend (Channel<PlayerEvent>) -> Unit) =
        runBlocking {
            coroutineScope {
                val events = Channel<PlayerEvent>(Channel.UNLIMITED)
                val collector = launch(start = CoroutineStart.UNDISPATCHED) { engine.events.collect { events.send(it) } }
                try {
                    block(events)
                } finally {
                    collector.cancel()
                }
            }
        }

    private suspend fun awaitStatus(status: PlaybackStatus) = withTimeout(10_000) { engine.status.first { it == status } }

    @Test
    fun playsToneToTheEnd() =
        withEvents { events ->
            val started = System.nanoTime()
            engine.load(tone.absolutePath)
            awaitStatus(PlaybackStatus.PLAYING)
            val duration = withTimeout(5_000) { engine.durationMs.first { it != null } }!!
            assertTrue("duration $duration", duration in 2_900..3_100)
            withTimeout(5_000) { engine.positionMs.first { it in 500..2_500 } }

            val event = withTimeout(10_000) { events.receive() }
            val tookMs = (System.nanoTime() - started) / 1_000_000
            println("tone: duration=${duration}ms, ended after ${tookMs}ms")
            assertEquals(PlayerEvent.Ended, event)
            assertEquals(PlaybackStatus.ENDED, engine.status.value)
            assertEquals(duration, engine.positionMs.value)
            assertTrue("played in real time, took $tookMs ms", tookMs >= 2_500)
        }

    @Test
    fun pauseSeekVolumeSpeedAndStop() =
        withEvents { events ->
            engine.load(tone.absolutePath, playWhenReady = false)
            awaitStatus(PlaybackStatus.PAUSED)
            withTimeout(5_000) { engine.durationMs.first { it != null } }

            engine.seekTo(1_500)
            delay(400)
            val paused = engine.positionMs.value
            assertTrue("seeked to $paused", paused in 1_400..1_600)
            delay(400)
            assertEquals("no movement while paused", paused, engine.positionMs.value)

            engine.setVolume(0.4f)
            withTimeout(5_000) { engine.volume.first { it == 0.4f } }
            engine.setSpeed(1.5f)
            withTimeout(5_000) { engine.speed.first { it == 1.5f } }
            engine.setSpeed(10f) // clamped
            withTimeout(5_000) { engine.speed.first { it == 4f } }
            engine.setSpeed(1f)

            engine.play()
            awaitStatus(PlaybackStatus.PLAYING)
            withTimeout(5_000) { engine.positionMs.first { it > paused + 200 } }

            engine.stop()
            awaitStatus(PlaybackStatus.IDLE)
            assertNull(engine.durationMs.value)
            delay(300)
            assertTrue("stop is not an ending or an error", events.tryReceive().isFailure)
        }

    /** The player controller silences the old song and loads the next one straight away. */
    @Test
    fun loadRightAfterStopPlays() =
        withEvents { events ->
            engine.load(tone.absolutePath)
            awaitStatus(PlaybackStatus.PLAYING)
            engine.stop()
            engine.load(tone.absolutePath)
            assertEquals(PlaybackStatus.LOADING, engine.status.value)
            awaitStatus(PlaybackStatus.PLAYING)
            withTimeout(5_000) { engine.positionMs.first { it >= 500 } }
            delay(300)
            assertEquals("stays playing", PlaybackStatus.PLAYING, engine.status.value)
            assertTrue("no events yet", events.tryReceive().isFailure)
            assertEquals(PlayerEvent.Ended, withTimeout(10_000) { events.receive() })
        }

    @Test
    fun startPositionAndPlayAgainAfterTheEnd() =
        withEvents { events ->
            engine.load(tone.absolutePath, startPositionMs = 2_000)
            awaitStatus(PlaybackStatus.PLAYING)
            assertTrue("started at ${engine.positionMs.value}", engine.positionMs.value >= 1_900)
            assertEquals(PlayerEvent.Ended, withTimeout(5_000) { events.receive() })

            engine.play() // from the start again
            awaitStatus(PlaybackStatus.PLAYING)
            withTimeout(5_000) { engine.positionMs.first { it in 1..1_500 } }
        }

    @Test
    fun sendsHeadersOverHttp() {
        // Serves the tone only when the right header arrives (the value has a comma on purpose).
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val bytes = tone.readBytes()
        server.createContext("/tone.wav") { exchange ->
            val ok = exchange.requestHeaders.getFirst("X-Yuma-Test") == "yes, please"
            if (ok) {
                exchange.responseHeaders.add("Content-Type", "audio/wav")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            } else {
                exchange.sendResponseHeaders(403, -1)
                exchange.close()
            }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/tone.wav?sig=secret"
            withEvents { events ->
                engine.load(url, headers = mapOf("X-Yuma-Test" to "yes, please"))
                awaitStatus(PlaybackStatus.PLAYING)
                withTimeout(5_000) { engine.durationMs.first { it != null } }

                engine.load(url) // no header: refused by the server
                val event = withTimeout(10_000) { events.receive() }
                println("without header: $event")
                assertTrue(event is PlayerEvent.Error)
                assertFalse("no address in messages", (event as PlayerEvent.Error).message.contains("secret"))
                awaitStatus(PlaybackStatus.IDLE)
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun missingFileIsAnError() =
        withEvents { events ->
            engine.load(File(tone.parentFile, "missing.wav").absolutePath)
            val event = withTimeout(10_000) { events.receive() }
            println("missing file: $event")
            assertTrue(event is PlayerEvent.Error)
            awaitStatus(PlaybackStatus.IDLE)
        }

    @Test
    fun audioFiltersApplyWhilePlaying() =
        withEvents { events ->
            engine.load(tone.absolutePath)
            awaitStatus(PlaybackStatus.PLAYING)

            engine.setAudioFilters(listOf("dynaudnorm=f=500", "volume=0.5"))
            delay(300)
            val filters = engine.readProperty("af").orEmpty()
            println("af=$filters")
            assertTrue(filters, filters.contains("dynaudnorm") && filters.contains("volume"))
            assertTrue("valid filters raise no error", events.tryReceive().isFailure)
            assertEquals(PlaybackStatus.PLAYING, engine.status.value)

            engine.setAudioFilters(listOf("nosuchfilter"))
            val event = withTimeout(5_000) { events.receive() }
            println("bad filter: $event")
            assertTrue(event is PlayerEvent.Error)
            // A refused filter must not stop the song, and the good filters stay.
            val position = engine.positionMs.value
            withTimeout(2_000) { engine.positionMs.first { it > position + 200 } }
            assertEquals(PlaybackStatus.PLAYING, engine.status.value)
            assertTrue(engine.readProperty("af").orEmpty().contains("dynaudnorm"))

            engine.setAudioFilters(emptyList())
            delay(300)
            assertEquals("", engine.readProperty("af"))
        }

    @Test
    fun addressesAreHiddenInLogs() {
        assertEquals(
            "Opening https://rr1.googlevideo.com/videoplayback?… failed",
            MpvPlayerEngine.redact("Opening https://rr1.googlevideo.com/videoplayback?ip=1.2.3.4&sig=abc failed"),
        )
    }
}

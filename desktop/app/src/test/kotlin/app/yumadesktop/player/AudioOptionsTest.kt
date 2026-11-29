/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import app.yumadesktop.settings.AudioNormalizationKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.SkipSilenceKey
import app.yumadesktop.stream.ResolvedStream
import app.yumadesktop.stream.StreamResolver
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.innertube.models.response.PlayerResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Task 2.10: which player filters the sound settings give, and that the real player takes them. */
class AudioOptionsTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun levellingTurnsLoudSongsDownAndQuietOnesUpWithinLimits() {
        assertEquals(-9.27, normalizationGainDb(9.27), 0.001)
        assertEquals(2.0, normalizationGainDb(-2.0), 0.001)
        assertEquals("at most +3 dB", 3.0, normalizationGainDb(-12.0), 0.02)
        assertEquals("at most -12 dB", -12.04, normalizationGainDb(30.0), 0.02)
        assertEquals(0.0, normalizationGainDb(null), 0.0)
        assertEquals(0.0, normalizationGainDb(Double.NaN), 0.0)
    }

    @Test
    fun filtersFollowTheSettings() {
        val both = AudioOptions(normalize = true, skipSilence = true)
        assertEquals(listOf(SKIP_SILENCE_FILTER, "volume=-9.27dB"), audioFilters(both, 9.27))
        assertEquals(listOf("volume=2.00dB", "alimiter=limit=0.98:level=disabled"), audioFilters(AudioOptions(), -2.0))
        assertEquals(emptyList<String>(), audioFilters(AudioOptions(normalize = false), 9.27))
        assertEquals(emptyList<String>(), audioFilters(AudioOptions(), null))
    }

    @Test
    fun loudnessComesFromWhicheverFieldIsThere() {
        val audio = PlayerResponse.PlayerConfig.AudioConfig(loudnessDb = null, perceptualLoudnessDb = -4.73)
        assertEquals(9.27, StreamResolver.loudnessDb(null, audio)!!, 0.001)
        assertEquals(1.5, StreamResolver.loudnessDb(1.5, audio)!!, 0.0)
        assertEquals(2.5, StreamResolver.loudnessDb(null, audio.copy(loudnessDb = 2.5))!!, 0.0)
        assertEquals(null, StreamResolver.loudnessDb(null, null))
    }

    @Test
    fun changingASettingAppliesToThePlayingSongWithoutLoadingItAgain() {
        val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
        val engine = FakeEngine()
        val streams =
            StreamSource { id ->
                ResolvedStream(id, "https://x.test/$id", emptyMap(), 251, "audio/webm", 150_000, 200_000, 6.0, Long.MAX_VALUE, "T", "anon")
            }
        val player = PlayerController(streams, { engine }, settings)
        try {
            player.play(testTracks("a"))
            waitFor("level applied") { engine.filters == listOf("volume=-6.00dB") }
            runBlocking { settings.set(SkipSilenceKey, true) }
            waitFor("silence") { engine.filters == listOf(SKIP_SILENCE_FILTER, "volume=-6.00dB") }
            runBlocking { settings.set(AudioNormalizationKey, false) }
            waitFor("no level") { engine.filters == listOf(SKIP_SILENCE_FILTER) }
            runBlocking { settings.set(SkipSilenceKey, false) }
            waitFor("none") { engine.filters.isEmpty() }
            assertEquals(1, engine.loads.size)
        } finally {
            player.close()
            runBlocking { settings.close() }
        }
    }

    @Test
    fun theRealPlayerAcceptsTheFilters() =
        runBlocking {
            val tone = File(javaClass.getResource("/player/tone-3s.wav")!!.toURI())
            val engine = MpvPlayerEngine.create(audioOutput = "null")
            val events = Channel<PlayerEvent>(Channel.UNLIMITED)
            val collecting = launch(start = CoroutineStart.UNDISPATCHED) { engine.events.collect { events.send(it) } }
            try {
                engine.setAudioFilters(audioFilters(AudioOptions(skipSilence = true), -2.0))
                engine.load(tone.absolutePath)
                withTimeout(10_000) { engine.status.first { it == PlaybackStatus.PLAYING } }
                delay(300)
                engine.setAudioFilters(audioFilters(AudioOptions(), 9.0))
                delay(300)
                val active = engine.readProperty("af").orEmpty()
                assertTrue(active, "volume=-9.00dB" in active)
                val first = withTimeout(10_000) { events.receive() }
                assertEquals("no filter was refused", PlayerEvent.Ended, first)
            } finally {
                collecting.cancel()
                engine.close()
            }
        }
}

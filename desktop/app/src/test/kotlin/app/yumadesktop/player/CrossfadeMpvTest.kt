/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import app.yumadesktop.settings.CrossfadeSecondsKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.stream.ResolvedStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.sin

/**
 * Task 10.2 with the real player (libmpv, silent audio output): two generated 30-second tones,
 * a 3-second crossfade. Samples both engines every 50 ms: the next tone is playing before the
 * first stops (no gap), and the volumes libmpv reports never add up to more than the chosen one.
 */
class CrossfadeMpvTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val engines = CopyOnWriteArrayList<MpvPlayerEngine>()
    private lateinit var controller: PlayerController

    /** A 30 s, 8 kHz mono sine tone as a WAV file. */
    private fun tone(
        name: String,
        hz: Double,
    ): File {
        val rate = 8_000
        val samples = rate * 30
        val file = File(temp.root, "$name.wav")
        DataOutputStream(file.outputStream().buffered()).use { out ->
            fun int(v: Int) = out.writeInt(Integer.reverseBytes(v))

            fun short(v: Int) = out.writeShort(java.lang.Short.reverseBytes(v.toShort()).toInt())
            out.writeBytes("RIFF")
            int(36 + samples * 2)
            out.writeBytes("WAVEfmt ")
            int(16)
            short(1)
            short(1)
            int(rate)
            int(rate * 2)
            short(2)
            short(16)
            out.writeBytes("data")
            int(samples * 2)
            for (i in 0 until samples) short((sin(2 * PI * hz * i / rate) * 8_000).toInt())
        }
        return file
    }

    /** This process's working set, as Windows counts it (for the record only). */
    private fun workingSetMb(): Long? =
        runCatching {
            val pid = ProcessHandle.current().pid()
            val process = ProcessBuilder("powershell", "-NoProfile", "-Command", "(Get-Process -Id $pid).WorkingSet64").redirectErrorStream(true).start()
            process.inputStream.bufferedReader().readText().trim().toLong() / (1024 * 1024)
        }.getOrNull()

    @After
    fun tearDown() = controller.close()

    @Test
    fun twoRealPlayersOverlapAndNeverPlayLouderThanChosen() {
        val files = mapOf("a" to tone("a", 440.0), "b" to tone("b", 660.0))
        val streams =
            StreamSource { id ->
                ResolvedStream(id, files.getValue(id).absolutePath, emptyMap(), 0, "audio/wav", 128_000, 30_000, null, Long.MAX_VALUE, "FILE", "")
            }
        val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
        runBlocking { settings.set(CrossfadeSecondsKey, 3) }
        controller = PlayerController(streams, { MpvPlayerEngine.create(audioOutput = "null").also { engines += it } }, settings = settings)
        Thread.sleep(300)
        controller.play(listOf(Track("a", "Tone A", "Test", durationSeconds = 30), Track("b", "Tone B", "Test", durationSeconds = 30)), 0)
        waitFor("a plays", 10_000) { controller.state.value.status == PlaybackStatus.PLAYING }
        waitFor("a's length", 10_000) { (controller.durationMs.value ?: 0) in 29_000..31_000 }
        val before = workingSetMb()
        controller.seekTo(24_500)

        data class Sample(
            val ms: Long,
            val a: PlaybackStatus,
            val aVolume: Float,
            val b: PlaybackStatus?,
            val bVolume: Float,
            val bPosition: Long,
        )
        val samples = mutableListOf<Sample>()
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < 9_000) {
            val first = engines[0]
            val second = engines.getOrNull(1)
            samples +=
                Sample(
                    System.currentTimeMillis() - start,
                    first.status.value,
                    first.volume.value,
                    second?.status?.value,
                    second?.volume?.value ?: 0f,
                    second?.positionMs?.value ?: 0,
                )
            Thread.sleep(50)
        }
        val overlap = samples.filter { it.a == PlaybackStatus.PLAYING && it.b == PlaybackStatus.PLAYING && it.bPosition > 0 }
        val loudest = samples.maxOf { (if (it.a == PlaybackStatus.PLAYING) it.aVolume else 0f) + (if (it.b == PlaybackStatus.PLAYING) it.bVolume else 0f) }
        val firstStopped = samples.firstOrNull { it.b == PlaybackStatus.PLAYING && it.a != PlaybackStatus.PLAYING }
        println("memory of this test process: $before MB with one player, ${workingSetMb()} MB with two")
        println("crossfade real: ${samples.size} samples, both playing for ${overlap.size * 50} ms, loudest sum $loudest, first stopped at ${firstStopped?.ms} ms")
        for (s in samples.filterIndexed { i, _ -> i % 10 == 0 }) println("  ${s.ms} ms: a=${s.a} ${"%.2f".format(s.aVolume)}  b=${s.b} ${"%.2f".format(s.bVolume)} @${s.bPosition}")

        assertEquals("b", controller.queue.state.value.current?.track?.id)
        assertEquals("two engines, no more", 2, engines.size)
        assertTrue("both played together for most of the 3 s fade (${overlap.size * 50} ms)", overlap.size * 50 >= 2_000)
        assertTrue("never louder than chosen ($loudest)", loudest <= 1.05f)
        assertTrue("the first tone stopped after the fade", firstStopped != null)
        val end = samples.last()
        assertEquals(PlaybackStatus.PLAYING, end.b)
        assertEquals(1f, end.bVolume, 0.01f)
    }
}

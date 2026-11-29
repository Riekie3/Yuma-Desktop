/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import app.yumadesktop.settings.AudioNormalizationKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.SkipSilenceKey
import app.yumadesktop.stream.StreamResolver
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Done check of task 2.10: switching the sound settings during a real song, on the real sound
 * device (volume 0), must not restart it or stop it for longer than half a second. Pass
 * `-Dyuma.testAo=null` on a machine without a sound device.
 */
class SoundToggleNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun switchingDoesNotInterruptTheSong() {
        val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
        val resolver = StreamResolver(YouTubeSession(settings), temp.newFolder("cache"))
        var engine: MpvPlayerEngine? = null
        val output = System.getProperty("yuma.testAo") ?: "wasapi"
        val player =
            PlayerController({ resolver.resolve(it) }, { MpvPlayerEngine.create(output).also { engine = it } }, settings)
        try {
            player.setVolume(0f)
            // Debussy: quiet and loud passages, and a level that needs changing.
            player.play(listOf(Track("X-Xxqt6Xdio", "Clair de lune", "Debussy")))
            waitFor("playing", 60_000) { player.state.value.status == PlaybackStatus.PLAYING && player.positionMs.value > 5_000 }
            println("normal: longest pause between position reports ${longestStall(player, 3_000)} ms")
            val toggles =
                listOf(
                    "normalize off" to suspend { settings.set(AudioNormalizationKey, false) },
                    "normalize on" to suspend { settings.set(AudioNormalizationKey, true) },
                    "skip silence on" to suspend { settings.set(SkipSilenceKey, true) },
                    "skip silence off" to suspend { settings.set(SkipSilenceKey, false) },
                    "skip silence on again" to suspend { settings.set(SkipSilenceKey, true) },
                    "normalize off with silence on" to suspend { settings.set(AudioNormalizationKey, false) },
                    "both off" to suspend { settings.set(SkipSilenceKey, false) },
                )
            for ((name, toggle) in toggles) {
                val before = player.positionMs.value
                runBlocking { toggle() }
                val stall = longestStall(player, 2_000)
                val moved = player.positionMs.value - before
                println("$name: longest pause $stall ms, song moved $moved ms in 2 s, af=${engine!!.readProperty("af")}")
                assertTrue("$name stalled $stall ms", stall <= 500)
                assertTrue("$name moved $moved ms", moved in 1_500..4_000)
                assertEquals(PlaybackStatus.PLAYING, player.state.value.status)
            }
            assertEquals("the song was loaded once", 1, player.loadNumber)
        } finally {
            player.close()
            runBlocking { settings.close() }
        }
    }

    /** Over [durationMs]: the longest time the song position did not move forward. */
    private fun longestStall(
        player: PlayerController,
        durationMs: Long,
    ): Long {
        val start = System.nanoTime()
        var last = player.positionMs.value
        var lastMove = start
        var longest = 0L
        while (System.nanoTime() - start < durationMs * 1_000_000) {
            val position = player.positionMs.value
            val now = System.nanoTime()
            assertTrue("went back from $last to $position", position >= last - 250)
            if (position != last) {
                longest = maxOf(longest, (now - lastMove) / 1_000_000)
                last = position
                lastMove = now
            }
            Thread.sleep(5)
        }
        return maxOf(longest, (System.nanoTime() - lastMove) / 1_000_000)
    }
}

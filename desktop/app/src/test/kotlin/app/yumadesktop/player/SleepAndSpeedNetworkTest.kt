/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import app.yumadesktop.settings.SettingsStore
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
 * Done check of task 2.9 with the real player and a real song (silent output): a changed speed
 * really moves through the song faster or slower, and a 1-minute sleep timer stops it.
 */
class SleepAndSpeedNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun speedChangesAndAOneMinuteTimerPauses() {
        val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
        val resolver = StreamResolver(YouTubeSession(settings), temp.newFolder("cache"))
        var engine: MpvPlayerEngine? = null
        val player = PlayerController({ resolver.resolve(it) }, { MpvPlayerEngine.create("null").also { engine = it } })
        val timer = SleepTimer(player)
        try {
            player.play(listOf(Track("sOnqjkJTMaA", "Thriller", "Michael Jackson")))
            waitFor("playing", 60_000) { player.state.value.status == PlaybackStatus.PLAYING && player.positionMs.value > 1_000 }

            for (speed in listOf(1f, 2f, 0.5f, 1f)) {
                player.setSpeed(speed)
                Thread.sleep(1_500)
                val from = player.positionMs.value
                val start = System.nanoTime()
                Thread.sleep(4_000)
                val rate = (player.positionMs.value - from) / ((System.nanoTime() - start) / 1e6)
                println("speed $speed: moved %.2f s of song per second, mpv speed=%s".format(rate, engine!!.readProperty("speed")))
                assertEquals(speed.toDouble(), rate, speed * 0.15)
            }

            timer.start(1)
            val started = System.currentTimeMillis()
            var lastLog = 0L
            while (player.state.value.status != PlaybackStatus.PAUSED) {
                val elapsed = System.currentTimeMillis() - started
                check(elapsed < 75_000) { "the timer did not pause" }
                if (elapsed - lastLog >= 5_000 || elapsed > 50_000 && elapsed - lastLog >= 2_000) {
                    lastLog = elapsed
                    println("${elapsed / 1000.0} s: ${timer.state.value}, mpv volume=${engine!!.readProperty("volume")}")
                }
                Thread.sleep(100)
            }
            val took = System.currentTimeMillis() - started
            println("Paused after ${took / 1000.0} s")
            assertTrue("took $took ms", took in 59_000..62_000)
            waitFor("off") { timer.state.value == SleepState.Off }
            val stoppedAt = player.positionMs.value
            Thread.sleep(2_000)
            assertEquals("stays stopped", stoppedAt, player.positionMs.value)
            assertEquals("full volume again", 100.0, engine!!.readProperty("volume")!!.toDouble(), 0.1)
        } finally {
            timer.close()
            player.close()
            runBlocking { settings.close() }
        }
    }
}

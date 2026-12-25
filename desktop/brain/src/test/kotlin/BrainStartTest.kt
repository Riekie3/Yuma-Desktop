/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.testTracks
import app.yumadesktop.player.waitFor
import app.yumadesktop.settings.AutoLoadMoreKey
import app.yumadesktop.settings.PreloadQueueLyricsEnabledKey
import app.yumadesktop.settings.SponsorBlockEnabledKey
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BrainStartTest {
    @get:Rule
    val temp = TemporaryFolder()

    /** Nothing that would ask the internet for a made-up song is left on. */
    private fun quiet(harness: Harness) =
        runBlocking {
            val settings = harness.core.app!!.settings
            settings.set(AutoLoadMoreKey, false)
            settings.set(SponsorBlockEnabledKey, false)
            settings.set(PreloadQueueLyricsEnabledKey, false)
        }

    @Test
    fun theQueueComesBackPausedAfterARestart() {
        val data = temp.newFolder("data")
        Harness(data).use { first ->
            val ready = first.start()
            assertEquals("true", ready["needsSetup"]!!.jsonPrimitive.content)
            assertTrue((ready["queue"]!!.jsonObject["tracks"] as JsonArray).isEmpty())
            quiet(first)
            val player = first.core.app!!.koin.get<PlayerController>()
            player.play(testTracks("abc"), 1)
            waitFor("the song to load") { first.engines.any { it.loads.isNotEmpty() } }
        }
        Harness(data).use { second ->
            val queue = second.start()["queue"]!!.jsonObject
            assertEquals(3, (queue["tracks"] as JsonArray).size)
            assertEquals(1, queue["currentIndex"]!!.jsonPrimitive.int)
            val state = second.core.app!!.koin.get<PlayerController>().state.value
            // "Paused" as the app means it after a restart (see QueuePersistenceTest): nothing is
            // loaded yet, so the state is IDLE and the button says "play".
            assertEquals(PlaybackStatus.IDLE, state.status)
            assertFalse(state.showsPause)
            assertTrue("nothing may be loaded before \"play\"", second.engines.all { it.loads.isEmpty() })
        }
    }

    @Test
    fun aDamagedSettingsFileStartsWithDefaults() {
        val data = temp.newFolder("damaged")
        File(data, "settings.preferences_pb").writeText("this is not a settings file")
        Harness(data).use { harness ->
            assertEquals("true", harness.start()["needsSetup"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun closingTwiceOrEarlyAndStartingTwiceDoNoHarm() {
        val data = temp.newFolder("twice")
        Harness(data).use { harness ->
            harness.call("""{"do":"stop"}""") // before any start
            harness.await { "stopped" in it }
            harness.core.start(harness.options())
            harness.core.start(harness.options()) // at once, before "ready"
            harness.call("""{"do":"stop"}""") // and closed before anyone saw "ready"
            harness.call("""{"do":"stop"}""")
            harness.await { "ready" in it }
            harness.await { "stopped" in it }
            harness.await { "stopped" in it }
            assertTrue("a second \"ready\" or a failure arrived", harness.drain().isEmpty())
        }
    }

    @Test
    fun aDevelopmentBuildRefusesTheRealDataFolder() {
        val appData = temp.newFolder("Roaming")
        val real = File(appData, "YumaDesktop")
        for (asked in listOf(real.path, real.path.uppercase() + "\\", File(real, "inside").path, "${appData.path}\\x\\..\\YumaDesktop", "")) {
            Harness(File(asked), appData = appData.path).use { harness ->
                harness.core.start(harness.options(data = asked))
                val failed = harness.await { "failed" in it }["failed"]!!.jsonObject
                assertEquals(asked, "REAL_DATA_FOLDER", failed["code"]!!.jsonPrimitive.content)
            }
        }
        assertFalse("nothing may be created there", real.exists())
        assertFalse(isRealData(File(appData, "YumaDesktop-RustDev").path, appData.path))
    }

    @Test
    fun aMessageThatCannotBeReadIsNotQuotedInTheLog() {
        val data = temp.newFolder("quoted")
        Harness(data).use { harness ->
            harness.start()
            harness.call("""{"do":"signin_cookie","service":"youtube","cookie":"SAPISID=hush-1" oops""")
            harness.call("""{"do":"signin_cookie","service":"youtube","cookie":{"SAPISID":"hush-2"}}""")
            harness.call("""{"do":"set","key":"proxyPassword","value":"hush-3","more":}""")
        }
        val log = File(data, "logs").walk().filter { it.isFile }.joinToString("") { it.readText() }
        assertTrue("the failures are in the log", "A message failed" in log)
        assertFalse("a secret is in the log", "hush" in log)
    }

    @Test
    fun noThreadOfOursLivesOnAfterStop() {
        val data = temp.newFolder("threads")

        fun names() = Thread.getAllStackTraces().keys.filter { it.isAlive }.map { it.name }

        // Shared pools of Kotlin, Java and the libraries; they are not started or ended by us.
        val shared = Regex("DefaultDispatcher-worker-.*|kotlinx\\.coroutines\\..*|Common-Cleaner|ForkJoinPool.*|process reaper.*|Attach Listener")
        val before = names().toSet()
        Harness(data).use { harness ->
            harness.start()
            quiet(harness)
            harness.call("""{"do":"shown"}""")
            harness.core.app!!.koin.get<PlayerController>().play(testTracks("abc"), 0)
            waitFor("the song to load") { harness.engines.any { it.loads.isNotEmpty() } }
        }
        var left = emptyList<String>()
        val end = System.currentTimeMillis() + 8_000
        do {
            left = names().filter { it !in before && !shared.matches(it) }
            if (left.isEmpty()) break
            Thread.sleep(100)
        } while (System.currentTimeMillis() < end)
        assertEquals("threads left after stop", emptyList<String>(), left.sorted())
    }
}

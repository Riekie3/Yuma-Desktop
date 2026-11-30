/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import app.yumadesktop.settings.PersistentQueueKey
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
import kotlin.random.Random

/** The queue across a restart, with a fake player and a real file (runs offline). */
class QueuePersistenceTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val file by lazy { File(temp.root, "queue.json") }
    private val settings by lazy { SettingsStore(File(temp.root, "s.preferences_pb")) }

    @After
    fun tearDown() = runBlocking { settings.close() }

    /** One run of the app: a player and its saver, closed in the app's order. */
    private inner class Run(
        filter: suspend (SavedQueue) -> SavedQueue = { it },
        queue: QueueManager = QueueManager(Random(7)),
    ) : AutoCloseable {
        val engine = FakeEngine()
        val streams = FakeStreams()
        val player = PlayerController(streams, { engine }, queue = queue)
        val saver = QueuePersistence(player, file, settings, filter, soonMs = 20, whilePlayingMs = 40)

        fun play(
            songs: String = "abcde",
            start: Int = 0,
        ) {
            player.play(testTracks(songs), start)
            waitFor("playing") { engine.loads.isNotEmpty() }
        }

        fun at(positionMs: Long) {
            engine.positionMs.value = positionMs
            waitFor("position") { player.positionMs.value == positionMs }
        }

        fun restored() = waitFor("restored") { player.queue.state.value.entries.isNotEmpty() }

        override fun close() {
            saver.close()
            player.close()
        }
    }

    private val Run.ids get() = player.queue.state.value.entries.joinToString("") { it.track.id }

    @Test
    fun closingMidSongComesBackAtTheSameSongAndPlace() {
        Run().use {
            it.play(start = 2)
            it.at(83_000)
        }
        Run().use {
            it.restored()
            assertEquals("abcde", it.ids)
            assertEquals("c", it.player.queue.state.value.current?.track?.id)
            assertEquals(83_000L, it.player.positionMs.value)
            assertEquals(200_000L, it.player.durationMs.value)
            assertEquals(PlaybackStatus.IDLE, it.player.state.value.status)
            assertFalse(it.player.state.value.showsPause)
            Thread.sleep(100)
            assertTrue("nothing is loaded until play", it.streams.requests.isEmpty() && it.engine.loads.isEmpty())

            it.player.togglePlayPause()
            waitFor("playing") { it.engine.loads.isNotEmpty() }
            assertEquals(FakeEngine.Load("c", 83_000, true), it.engine.loads.single())
        }
    }

    @Test
    fun movingInARestoredSongDoesNotStartIt() {
        Run().use {
            it.play()
            it.at(50_000)
        }
        Run().use {
            it.restored()
            it.player.seekTo(10_000)
            it.player.seekBy(5_000)
            assertEquals(15_000L, it.player.positionMs.value)
            assertTrue(it.engine.loads.isEmpty())
        }
        Run().use {
            it.restored()
            assertEquals("the new place was saved", 15_000L, it.player.positionMs.value)
            it.player.next()
            waitFor("next") { it.engine.loads.isNotEmpty() }
            assertEquals(FakeEngine.Load("b", 0, true), it.engine.loads.single())
        }
    }

    @Test
    fun savedWhilePlayingEvenIfTheAppIsKilled() {
        val run = Run()
        run.play()
        run.at(31_000)
        waitFor("saved") { file.isFile && file.readText().contains("\"positionMs\":31000") }
        run.player.close() // no tidy shutdown
    }

    @Test
    fun shuffleAndRepeatComeBackAndShuffleOffRestoresTheOrder() {
        var shuffledOrder = ""
        Run().use {
            it.play(start = 1)
            it.player.queue.setShuffle(true)
            it.player.queue.setRepeat(RepeatMode.ALL)
            shuffledOrder = it.ids
        }
        Run().use {
            it.restored()
            assertEquals(shuffledOrder, it.ids)
            assertTrue(it.player.queue.state.value.shuffled)
            assertEquals(RepeatMode.ALL, it.player.queue.state.value.repeat)
            it.player.queue.setShuffle(false)
            assertEquals("abcde", it.ids)
            assertEquals("b", it.player.queue.state.value.current?.track?.id)
        }
    }

    @Test
    fun aSongChosenBeforeTheQueueWasReadWins() {
        Run().use { it.play() }
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        Run(filter = {
            gate.await()
            it
        }).use {
            it.play("xy")
            gate.complete(Unit)
            Thread.sleep(150)
            assertEquals("xy", it.ids)
        }
    }

    @Test
    fun offMeansNothingIsKept() {
        Run().use { it.play() }
        assertTrue(file.isFile)
        runBlocking { settings.set(PersistentQueueKey, false) }
        Run().use {
            Thread.sleep(150)
            assertTrue(it.player.queue.state.value.entries.isEmpty())
            it.play()
            Thread.sleep(150)
        }
        assertFalse(file.exists())
    }

    @Test
    fun aDamagedFileIsIgnoredAndReplaced() {
        file.writeText("{ not json")
        Run().use {
            Thread.sleep(150)
            assertTrue(it.player.queue.state.value.entries.isEmpty())
            it.play("ab")
        }
        Run().use {
            it.restored()
            assertEquals("ab", it.ids)
        }
    }

    @Test
    fun filteringKeepsTheCurrentSongOrTakesTheNextOne() {
        val saved = SavedQueue(testTracks("abcde"), currentIndex = 2, shuffled = true, normalOrder = listOf(4, 3, 2, 1, 0), positionMs = 9_000)
        val withoutA = saved.filtered { it.id != "a" }
        assertEquals("c", withoutA.tracks[withoutA.currentIndex].id)
        assertEquals(9_000L, withoutA.positionMs)
        assertEquals(listOf("e", "d", "c", "b"), withoutA.normalOrder.map { withoutA.tracks[it].id })
        val withoutC = saved.filtered { it.id != "c" }
        assertEquals("d", withoutC.tracks[withoutC.currentIndex].id)
        assertEquals(0L, withoutC.positionMs)
        assertEquals(-1, saved.filtered { false }.currentIndex)
    }
}

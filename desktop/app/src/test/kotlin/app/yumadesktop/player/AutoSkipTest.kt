/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.settings.AutoSkipNextOnErrorKey
import app.yumadesktop.settings.LowDataModeKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.stream.AudioQuality
import app.yumadesktop.stream.AudioQualityKey
import app.yumadesktop.stream.StreamResolveException.Reason
import app.yumadesktop.stream.chosenQuality
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Task 2.11: one more try after an error, then on to the next song. */
class AutoSkipTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val engine = FakeEngine()
    private val streams = FakeStreams()
    private val notices = Notices()
    private val shown = CopyOnWriteArrayList<Notice>()
    private val listening =
        CoroutineScope(Dispatchers.Unconfined).apply {
            launch(start = CoroutineStart.UNDISPATCHED) { notices.messages.collect { shown += it } }
        }
    private var player = PlayerController(streams, { engine }, notices = notices)
    private var settings: SettingsStore? = null

    @After
    fun tearDown() {
        listening.cancel()
        player.close()
        settings?.let { runBlocking { it.close() } }
    }

    private val playing get() = player.queue.state.value.current?.track?.id

    private fun loaded(count: Int) =
        waitFor("load $count") { engine.loads.size == count && player.state.value.status == PlaybackStatus.PLAYING }

    @Test
    fun aBrokenStreamIsTriedAgainFromTheSamePlaceThenSkipped() {
        player.play(testTracks("abc"))
        loaded(1)
        engine.positionMs.value = 3_000
        waitFor("position") { player.positionMs.value == 3_000L }
        engine.positionMs.value = 0 // as the real player reports when it fails
        engine.fail()
        loaded(2)
        assertEquals(listOf("a"), streams.invalidated.toList())
        assertEquals(FakeEngine.Load("a", 3_000, true), engine.loads.last())
        assertEquals(emptyList<Notice>(), shown.toList())

        engine.fail()
        loaded(3)
        assertEquals("b", playing)
        assertEquals(0L, engine.loads.last().startMs)
        waitFor("message") { shown.toList() == listOf<Notice>(Notice.SongSkipped("Song a")) }
    }

    @Test
    fun aSongThatPlayedWellGetsAnotherTryLater() {
        player.play(testTracks("ab"))
        loaded(1)
        engine.fail()
        loaded(2)
        engine.positionMs.value = PlayerController.PLAYING_WELL_MS + 1_000
        waitFor("played on") { player.positionMs.value > PlayerController.PLAYING_WELL_MS }
        engine.fail()
        loaded(3)
        assertEquals("a", playing)
        assertEquals(PlayerController.PLAYING_WELL_MS + 1_000, engine.loads.last().startMs)
    }

    @Test
    fun anUnavailableSongIsSkippedWithoutASecondTry() {
        streams.failures["a"] = Reason.UNAVAILABLE
        streams.failures["b"] = Reason.NETWORK
        player.play(testTracks("abc"))
        loaded(1)
        assertEquals("c", playing)
        assertEquals(listOf("a", "b", "b", "c"), streams.requests.toList())
        waitFor("messages") { shown.size == 2 }
    }

    @Test
    fun givesUpAfterThreeSkipsInARow() {
        "abcde".forEach { streams.failures[it.toString()] = Reason.UNAVAILABLE }
        player.play(testTracks("abcdef"))
        waitFor("stopped") { player.state.value.problem == PlaybackProblem.UNAVAILABLE }
        assertEquals("d", playing)
        assertEquals(PlayerController.MAX_SKIPS_IN_ROW, shown.size)
        // The user can move on by hand, and skipping works again.
        player.next()
        waitFor("e skipped to f") { engine.loads.lastOrNull()?.id == "f" }
    }

    @Test
    fun aBotCheckOrTheLastSongStopsWithTheReason() {
        streams.failures["a"] = Reason.BOT_CHECK
        player.play(testTracks("ab"))
        waitFor("bot check") { player.state.value.problem == PlaybackProblem.BOT_CHECK }
        assertEquals("a", playing)
        streams.failures["b"] = Reason.NETWORK
        player.next()
        waitFor("last song") { player.state.value.problem == PlaybackProblem.NETWORK }
        assertEquals("b", playing)
        assertEquals(emptyList<Notice>(), shown.toList())
    }

    @Test
    fun switchedOffItOnlyRetries() {
        player.close()
        val store = SettingsStore(File(temp.root, "s.preferences_pb")).also { settings = it }
        runBlocking { store.set(AutoSkipNextOnErrorKey, false) }
        player = PlayerController(streams, { engine }, store, notices = notices)
        Thread.sleep(300) // the setting is read in the background
        streams.failures["a"] = Reason.NETWORK
        player.play(testTracks("ab"))
        waitFor("stopped") { player.state.value.problem == PlaybackProblem.NETWORK }
        assertEquals(listOf("a", "a"), streams.requests.toList())
        assertEquals("a", playing)
    }

    @Test
    fun lowDataModeForcesLowQuality() =
        runBlocking {
            val store = SettingsStore(File(temp.root, "q.preferences_pb")).also { settings = it }
            suspend fun quality() = chosenQuality(store.data.first())
            assertEquals(AudioQuality.AUTO, quality())
            store.set(AudioQualityKey, "HIGH")
            assertEquals(AudioQuality.HIGH, quality())
            store.set(LowDataModeKey, true)
            assertEquals(AudioQuality.LOW, quality())
            store.set(LowDataModeKey, false)
            store.set(AudioQualityKey, "nonsense")
            assertEquals(AudioQuality.AUTO, quality())
        }
}

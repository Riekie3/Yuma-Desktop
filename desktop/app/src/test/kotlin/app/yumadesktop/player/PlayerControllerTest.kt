/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import app.yumadesktop.settings.PlayerVolumeKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.stream.StreamResolveException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PlayerControllerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val engine = FakeEngine()
    private val streams = FakeStreams()
    private var enginesMade = 0
    private val controller =
        PlayerController(
            streams,
            engineFactory = {
                enginesMade++
                engine
            },
        )

    @After
    fun tearDown() = controller.close()

    private val playing: String? get() = controller.queue.state.value.current?.track?.id

    private fun awaitLoads(count: Int) = waitFor("$count loads, have ${engine.loads}") { engine.loads.size >= count }

    private fun awaitStatus(status: PlaybackStatus) =
        waitFor("status $status, is ${controller.state.value}") { controller.state.value.status == status }

    private fun startSongs(
        names: String = "abc",
        index: Int = 0,
    ) {
        controller.play(testTracks(names), index)
        awaitStatus(PlaybackStatus.PLAYING)
    }

    @Test
    fun theEngineIsOnlyMadeWhenSomethingPlays() {
        assertEquals(0, enginesMade)
        controller.togglePlayPause() // empty queue: nothing to do
        controller.next()
        controller.previous()
        controller.setVolume(0.5f)
        assertEquals(0, enginesMade)
        startSongs()
        controller.next()
        awaitLoads(2)
        assertEquals(1, enginesMade)
        assertEquals("volume reaches the new engine", 0.5f, engine.volume.value)
    }

    @Test
    fun playLoadsTheClickedSongAndShowsItAtOnce() {
        streams.hold("b")
        controller.play(testTracks("abc"), 1)
        assertEquals("b", playing)
        assertEquals(PlaybackStatus.LOADING, controller.state.value.status)
        assertTrue(controller.state.value.showsPause)
        assertEquals("length known before the stream", 200_000L, controller.durationMs.value)
        streams.release("b")
        awaitStatus(PlaybackStatus.PLAYING)
        assertEquals(FakeEngine.Load("b", 0, true), engine.loads.single())
    }

    @Test
    fun positionAndDurationFollowTheEngine() {
        startSongs()
        engine.positionMs.value = 12_345
        engine.durationMs.value = 201_000
        waitFor("position") { controller.positionMs.value == 12_345L && controller.durationMs.value == 201_000L }
        engine.durationMs.value = null
        waitFor("fallback to the known length") { controller.durationMs.value == 200_000L }
    }

    @Test
    fun songsFollowEachOtherAndStopAtTheEnd() {
        startSongs("ab")
        engine.finish()
        awaitLoads(2)
        assertEquals("b", engine.loads.last().id)
        awaitStatus(PlaybackStatus.PLAYING)
        engine.finish()
        awaitStatus(PlaybackStatus.ENDED)
        assertFalse(controller.state.value.showsPause)
        assertEquals(2, engine.loads.size)

        controller.togglePlayPause() // plays the last song again
        awaitLoads(3)
        assertEquals("b", engine.loads.last().id)
    }

    @Test
    fun repeatOneAndRepeatAll() {
        startSongs("ab")
        controller.queue.setRepeat(RepeatMode.ONE)
        engine.finish()
        awaitLoads(2)
        assertEquals("a", engine.loads.last().id)
        awaitStatus(PlaybackStatus.PLAYING)
        controller.queue.setRepeat(RepeatMode.ALL)
        controller.next()
        awaitLoads(3)
        awaitStatus(PlaybackStatus.PLAYING)
        engine.finish()
        awaitLoads(4)
        assertEquals("a", engine.loads.last().id)
    }

    @Test
    fun pauseAndPlay() {
        startSongs()
        controller.togglePlayPause()
        awaitStatus(PlaybackStatus.PAUSED)
        assertFalse(controller.state.value.showsPause)
        controller.togglePlayPause()
        awaitStatus(PlaybackStatus.PLAYING)
        assertTrue(controller.state.value.showsPause)
        assertEquals("same song, not reloaded", 1, engine.loads.size)
    }

    @Test
    fun pausingWhileLoadingStartsTheSongPaused() {
        streams.hold("a")
        controller.play(testTracks("a"))
        controller.togglePlayPause()
        assertFalse(controller.state.value.showsPause)
        streams.release("a")
        awaitStatus(PlaybackStatus.PAUSED)
        assertEquals(FakeEngine.Load("a", 0, false), engine.loads.single())
    }

    @Test
    fun onlyTheLastClickedSongPlays() {
        streams.hold("a")
        controller.play(testTracks("abc"))
        waitFor("asked for a") { "a" in streams.requests }
        controller.next()
        awaitStatus(PlaybackStatus.PLAYING)
        streams.release("a") // too late: it was replaced
        Thread.sleep(100)
        assertEquals(listOf("b"), engine.loads.map { it.id })
        assertEquals("b", playing)
    }

    @Test
    fun theOldSongGoesQuietWhileTheNewOneLoads() {
        startSongs()
        val before = engine.stops
        streams.hold("b")
        controller.next()
        assertTrue(engine.stops > before)
        assertEquals(PlaybackStatus.LOADING, controller.state.value.status)
        assertEquals(0L, controller.positionMs.value)
        streams.release("b")
        awaitStatus(PlaybackStatus.PLAYING)
    }

    @Test
    fun aFailedSongShowsWhyAndPlayTriesAgain() {
        streams.failures["a"] = StreamResolveException.Reason.BOT_CHECK
        controller.play(testTracks("ab"))
        waitFor("problem") { controller.state.value.problem == PlaybackProblem.BOT_CHECK }
        assertEquals(PlaybackStatus.IDLE, controller.state.value.status)
        assertFalse(controller.state.value.showsPause)

        streams.failures.clear()
        controller.togglePlayPause()
        awaitStatus(PlaybackStatus.PLAYING)
        assertNull(controller.state.value.problem)
        assertEquals("a", engine.loads.single().id)
    }

    @Test
    fun aPlayerErrorShowsButARefusedSettingDoesNot() {
        startSongs()
        assertTrue(engine.events.tryEmit(PlayerEvent.Error("bad filter", trackFailed = false)))
        Thread.sleep(100)
        assertNull(controller.state.value.problem)
        assertEquals(PlaybackStatus.PLAYING, controller.state.value.status)

        engine.fail() // tried once more first
        awaitLoads(2)
        awaitStatus(PlaybackStatus.PLAYING)
        controller.select(controller.queue.state.value.entries.last().key) // nothing to skip to
        awaitLoads(3)
        awaitStatus(PlaybackStatus.PLAYING)
        engine.fail()
        awaitLoads(4)
        awaitStatus(PlaybackStatus.PLAYING)
        engine.fail()
        waitFor("problem") { controller.state.value.problem == PlaybackProblem.PLAYER }
        assertFalse(controller.state.value.showsPause)
    }

    @Test
    fun previousRestartsASongThatHasPlayedAWhile() {
        startSongs("abc", 1)
        engine.positionMs.value = PlayerController.RESTART_AFTER_MS + 1
        waitFor("position") { controller.positionMs.value > PlayerController.RESTART_AFTER_MS }
        controller.previous()
        assertEquals(listOf(0L), engine.seeks.toList())
        assertEquals("b", playing)

        controller.previous() // now at the start: really goes back
        awaitLoads(2)
        assertEquals("a", engine.loads.last().id)
        awaitStatus(PlaybackStatus.PLAYING)
        controller.previous() // first song, repeat off: just restarts
        assertEquals("a", playing)
        assertEquals(listOf(0L, 0L), engine.seeks.toList())
    }

    @Test
    fun seekingMovesTheSongOrStartsItThere() {
        startSongs("a")
        controller.seekTo(90_000)
        assertEquals(90_000L, controller.positionMs.value)
        assertEquals(listOf(90_000L), engine.seeks.toList())
        engine.finish()
        awaitStatus(PlaybackStatus.ENDED)
        controller.seekTo(30_000)
        awaitLoads(2)
        assertEquals(FakeEngine.Load("a", 30_000, true), engine.loads.last())
    }

    @Test
    fun selectingAndRemovingSongs() {
        startSongs("abcd")
        val keys = controller.queue.state.value.entries.map { it.key }
        controller.select(keys[2])
        awaitLoads(2)
        assertEquals("c", engine.loads.last().id)
        awaitStatus(PlaybackStatus.PLAYING)

        controller.remove(keys[0]) // not playing: nothing reloads
        assertEquals(2, engine.loads.size)
        controller.remove(keys[2]) // playing: the following song starts
        awaitLoads(3)
        assertEquals("d", engine.loads.last().id)
        awaitStatus(PlaybackStatus.PLAYING)

        val stops = engine.stops
        controller.remove(keys[3]) // playing and last: stops
        awaitStatus(PlaybackStatus.IDLE)
        assertTrue(engine.stops > stops)
        assertEquals(3, engine.loads.size)
        assertEquals("b", playing)
    }

    @Test
    fun removingTheSongWhilePausedKeepsItPaused() {
        startSongs("ab")
        controller.togglePlayPause()
        awaitStatus(PlaybackStatus.PAUSED)
        controller.remove(controller.queue.state.value.entries.first().key)
        awaitLoads(2)
        assertEquals(FakeEngine.Load("b", 0, false), engine.loads.last())
    }

    @Test
    fun volumeIsRememberedAndMuteRestoresIt() {
        val settings = SettingsStore(File(temp.root, "v.preferences_pb"))
        try {
            val first = PlayerController(streams, { engine }, settings)
            first.setVolume(0.3f)
            first.toggleMute()
            assertEquals(0f, first.volume.value)
            first.toggleMute()
            assertEquals(0.3f, first.volume.value)
            waitFor("saved") { runBlocking { settings.get(PlayerVolumeKey) } == 0.3f }
            first.close()

            val second = PlayerController(streams, { engine }, settings)
            waitFor("restored") { second.volume.value == 0.3f }
            second.close()
        } finally {
            runBlocking { settings.close() }
        }
    }
}

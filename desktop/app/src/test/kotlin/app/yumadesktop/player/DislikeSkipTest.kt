package app.yumadesktop.player

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class DislikeSkipTest {
    private val engine = FakeEngine()
    private val controller = PlayerController(FakeStreams(), engineFactory = { engine })
    private val ids = MutableStateFlow(emptySet<String>())
    private val skipper = DislikeSkipper(controller, ids)

    @After
    fun tearDown() {
        skipper.close()
        controller.close()
    }

    private val playing: String? get() = controller.queue.state.value.current?.track?.id

    private fun start(
        names: String,
        index: Int = 0,
    ) {
        controller.play(testTracks(names), index)
        waitFor("playing") { controller.state.value.status == PlaybackStatus.PLAYING }
    }

    private fun awaitSong(id: String) =
        waitFor("song $id, is $playing") { playing == id && controller.state.value.status == PlaybackStatus.PLAYING }

    @Test
    fun dislikingThePlayingSongMovesOn() {
        start("abc")
        ids.value = setOf("a")
        awaitSong("b")
    }

    @Test
    fun nextPreviousAndTheEndPassOverDislikedSongs() {
        start("abcd")
        controller.setDisliked(setOf("b"))
        controller.next()
        awaitSong("c")
        controller.previous()
        awaitSong("a")
        engine.finish()
        awaitSong("c")
    }

    @Test
    fun withNothingElseToPlayItPauses() {
        start("ab", 1)
        controller.setDisliked(setOf("b"))
        waitFor("paused") { !controller.state.value.showsPause }
        assertEquals("b", playing)
    }

    @Test
    fun playAllStartsAtTheFirstSongNotDislikedButAPickedSongPlays() {
        controller.setDisliked(setOf("a"))
        controller.play(testTracks("abc"))
        awaitSong("b")
        start("abc", 0)
        awaitSong("a")
    }

    @Test
    fun aSongOnlyWaitingToBeResumedIsNotLoaded() {
        val queue = QueueManager().apply { setQueue(testTracks("ab")) }
        controller.restore(queue.save())
        controller.setDisliked(setOf("a"))
        assertEquals("a", playing)
        assertFalse(controller.state.value.showsPause)
        assertEquals(emptyList<FakeEngine.Load>(), engine.loads.toList())
    }

    @Test
    fun aDislikedSongIsNotRepeatedAndAQueueOfThemEnds() {
        val queue = QueueManager().apply { setQueue(testTracks("ab")) }
        queue.setRepeat(RepeatMode.ONE)
        assertEquals("b", queue.onTrackEnded { it.id == "a" }?.track?.id)
        queue.setRepeat(RepeatMode.ALL)
        assertNull(queue.next { true })
    }
}

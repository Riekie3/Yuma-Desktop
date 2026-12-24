/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class EndlessQueueTest {
    private val engine = FakeEngine()
    private val controller = PlayerController(FakeStreams(), engineFactory = { engine })
    private val enabled = MutableStateFlow(true)
    private val busy = MutableStateFlow(false)
    private val asked = CopyOnWriteArrayList<String>()

    @Volatile
    private var answer: suspend (String) -> List<Track> = { testTracks("wxyz") }
    private var endless: EndlessQueue? = null

    private fun open() {
        endless =
            EndlessQueue(
                controller,
                similar = { id ->
                    asked += id
                    answer(id)
                },
                enabled = enabled,
                busy = busy,
            )
    }

    @After
    fun tearDown() {
        endless?.close()
        controller.close()
    }

    private val queued: String
        get() = controller.queue.state.value.entries.joinToString("") { it.track.id }
    private val playing: String? get() = controller.queue.state.value.current?.track?.id

    private fun start(
        names: String,
        index: Int = 0,
    ) {
        controller.play(testTracks(names), index)
        waitFor("playing") { controller.state.value.status == PlaybackStatus.PLAYING }
    }

    private fun awaitQueue(names: String) = waitFor("queue $names, is $queued") { queued == names }

    /** Long enough for a request that should not happen to have happened. */
    private fun settle() = Thread.sleep(300)

    @Test
    fun aQueueThatIsNearlyOverGetsSimilarSongs() {
        open()
        start("a")
        awaitQueue("awxyz")
        assertEquals(listOf("a"), asked.toList())
        assertEquals("a", playing)
    }

    @Test
    fun nothingIsAskedWhileMuchIsLeftAndThenTheLastSongLeads() {
        open()
        start("abcdef")
        settle()
        assertEquals(emptyList<String>(), asked.toList())
        controller.select(controller.queue.state.value.entries[3].key)
        awaitQueue("abcdefwxyz")
        assertEquals(listOf("f"), asked.toList())
    }

    @Test
    fun notWithRepeatOn() {
        controller.queue.setRepeat(RepeatMode.ALL)
        open()
        start("a")
        settle()
        assertEquals("a", queued)
    }

    @Test
    fun notWhenSwitchedOffUntilItIsSwitchedOn() {
        enabled.value = false
        open()
        start("a")
        settle()
        assertEquals("a", queued)
        enabled.value = true
        awaitQueue("awxyz")
    }

    @Test
    fun notWhileTheRestOfAListIsArriving() {
        busy.value = true
        open()
        start("a")
        settle()
        assertEquals("a", queued)
        busy.value = false
        awaitQueue("awxyz")
    }

    @Test
    fun songsAlreadyQueuedAndDislikedOnesAreLeftOut() {
        controller.setDisliked(setOf("z"))
        answer = { testTracks("abzxx") }
        open()
        start("ab")
        awaitQueue("abx")
    }

    @Test
    fun whenTheLastSongBringsNothingNewThePlayingOneIsTried() {
        answer = { id -> testTracks(if (id == "b") "ab" else "qrs") }
        open()
        start("ab")
        awaitQueue("abqrs")
        assertEquals(listOf("b", "a"), asked.toList())
    }

    @Test
    fun songsThatArriveAfterTheEndArePlayed() {
        val gate = CompletableDeferred<List<Track>>()
        answer = { gate.await() }
        open()
        start("a")
        waitFor("asked") { asked.isNotEmpty() }
        engine.finish()
        // Not showsPause: that turns false before the player has handled the end.
        waitFor("stopped") { !controller.state.value.playRequested }
        gate.complete(testTracks("x"))
        waitFor("song x, is $playing") { playing == "x" && controller.state.value.status == PlaybackStatus.PLAYING }
    }

    @Test
    fun aSleepTimerThatWaitedForTheEndStaysAsleep() {
        val gate = CompletableDeferred<List<Track>>()
        answer = { gate.await() }
        open()
        start("a")
        waitFor("asked") { asked.isNotEmpty() }
        controller.pauseWhenSongEnds {}
        engine.finish()
        // Not showsPause: that turns false before the player has handled the end.
        waitFor("stopped") { !controller.state.value.playRequested }
        gate.complete(testTracks("x"))
        awaitQueue("ax")
        settle()
        assertEquals("a", playing)
        assertFalse(controller.state.value.showsPause)
    }

    @Test
    fun anAnswerForAReplacedQueueIsDropped() {
        val gate = CompletableDeferred<List<Track>>()
        answer = { id -> if (id == "a") gate.await() else emptyList() }
        open()
        start("a")
        waitFor("asked") { asked.isNotEmpty() }
        controller.play(testTracks("bcdef"), 0)
        gate.complete(testTracks("x"))
        settle()
        assertEquals("bcdef", queued)
    }

    @Test
    fun afterAFailureItAsksAgainAtTheNextChange() {
        answer = { error("offline") }
        open()
        start("ab")
        waitFor("asked") { asked.isNotEmpty() }
        settle()
        assertEquals("ab", queued)
        answer = { testTracks("x") }
        controller.next()
        awaitQueue("abx")
    }

    @Test
    fun aRestoredQueueThatIsNotPlayingAsksNothing() {
        controller.restore(SavedQueue(testTracks("a"), currentIndex = 0))
        open()
        settle()
        assertEquals(emptyList<String>(), asked.toList())
        controller.togglePlayPause()
        awaitQueue("awxyz")
    }

    @Test
    fun theFillerSaysWhenItIsStillWorking() {
        val filler = QueueFiller(controller)
        val rest = CompletableDeferred<Unit>()
        val job =
            filler.play(
                flow {
                    emit(testTracks("a"))
                    rest.await()
                    emit(testTracks("b"))
                },
            )
        assertEquals(true, filler.filling.value)
        awaitQueue("a")
        rest.complete(Unit)
        waitFor("done") { job.isCompleted && !filler.filling.value }
        assertEquals("ab", queued)
        filler.close()
    }
}

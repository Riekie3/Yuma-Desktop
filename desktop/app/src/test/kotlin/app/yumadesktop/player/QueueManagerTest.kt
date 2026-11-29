/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Done check of task 2.3: every queue operation. Songs are named a, b, c… */
class QueueManagerTest {
    private fun tracks(names: String) = names.map { Track("id-$it", it.toString(), "artist") }

    private fun queue(
        names: String = "abcde",
        start: Int = 0,
        seed: Int = 7,
    ) = QueueManager(Random(seed)).apply { setQueue(tracks(names), start) }

    private val QueueManager.order: String get() = state.value.entries.joinToString("") { it.track.title }
    private val QueueManager.playing: String? get() = state.value.current?.track?.title

    private fun QueueManager.keyOf(name: String) = state.value.entries.first { it.track.title == name }.key

    // setQueue, add, clear

    @Test
    fun setQueueStartsWhereAsked() {
        val queue = queue(start = 2)
        assertEquals("abcde", queue.order)
        assertEquals("c", queue.playing)
        queue.setQueue(tracks("xy"), startIndex = 99)
        assertEquals("y", queue.playing)
        queue.setQueue(emptyList())
        assertNull(queue.playing)
        assertEquals(-1, queue.state.value.currentIndex)
    }

    @Test
    fun addAppendsAndStartsAnEmptyQueue() {
        val queue = QueueManager()
        queue.add(tracks("ab"))
        assertEquals("a", queue.playing)
        queue.next()
        queue.add(tracks("c"))
        assertEquals("abc", queue.order)
        assertEquals("b", queue.playing)
        queue.add(emptyList())
        assertEquals("abc", queue.order)
    }

    @Test
    fun theSameSongCanBeQueuedTwice() {
        val queue = queue("a")
        queue.add(tracks("a"))
        val keys = queue.state.value.entries.map { it.key }
        assertEquals(2, keys.distinct().size)
    }

    @Test
    fun clearEmptiesButKeepsTheModes() {
        val queue = queue()
        queue.setRepeat(RepeatMode.ALL)
        queue.setShuffle(true)
        queue.clear()
        assertEquals("", queue.order)
        assertNull(queue.playing)
        assertEquals(RepeatMode.ALL, queue.state.value.repeat)
        assertTrue(queue.state.value.shuffled)
        assertNull(queue.next())
        assertNull(queue.previous())
        assertNull(queue.onTrackEnded())
    }

    // playNext and moveToNext

    @Test
    fun playNextInsertsAfterTheCurrentSong() {
        val queue = queue(start = 1)
        queue.playNext(tracks("xy"))
        assertEquals("abxycde", queue.order)
        assertEquals("b", queue.playing)
        assertEquals("x", queue.next()?.track?.title)
        val empty = QueueManager()
        empty.playNext(tracks("z"))
        assertEquals("z", empty.playing)
    }

    @Test
    fun moveToNextWorksFromBothSides() {
        val queue = queue(start = 2)
        queue.moveToNext(queue.keyOf("e")) // from after the current song
        assertEquals("abced", queue.order)
        queue.moveToNext(queue.keyOf("a")) // from before it
        assertEquals("bcaed", queue.order)
        assertEquals("c", queue.playing)
        queue.moveToNext(queue.keyOf("c")) // the current song: nothing happens
        queue.moveToNext(999)
        assertEquals("bcaed", queue.order)
    }

    // move

    @Test
    fun reorderKeepsTheCurrentSongCurrent() {
        val queue = queue(start = 2)
        queue.move(0, 4)
        assertEquals("bcdea", queue.order)
        assertEquals("c", queue.playing)
        queue.move(1, 3) // the current song itself
        assertEquals("bdeca", queue.order)
        assertEquals("c", queue.playing)
        assertEquals("a", queue.next()?.track?.title)
        queue.move(0, 9) // out of range: ignored
        queue.move(-1, 0)
        assertEquals("bdeca", queue.order)
    }

    // remove

    @Test
    fun removingAnotherSongKeepsTheCurrentOne() {
        val queue = queue(start = 2)
        assertNull(queue.remove(queue.keyOf("a")))
        assertNull(queue.remove(queue.keyOf("e")))
        assertNull(queue.remove(999))
        assertEquals("bcd", queue.order)
        assertEquals("c", queue.playing)
    }

    @Test
    fun removingTheCurrentSongMovesToTheFollowingOne() {
        val queue = queue(start = 1)
        assertEquals("c", queue.remove(queue.keyOf("b"))?.track?.title)
        assertEquals("c", queue.playing)
    }

    @Test
    fun removingTheLastCurrentSongStopsUnlessRepeatingAll() {
        val queue = queue("abc", start = 2)
        assertNull(queue.remove(queue.keyOf("c")))
        assertEquals("b", queue.playing)

        val looping = queue("abc", start = 2)
        looping.setRepeat(RepeatMode.ALL)
        assertEquals("a", looping.remove(looping.keyOf("c"))?.track?.title)
        assertEquals("a", looping.playing)
    }

    @Test
    fun removingTheOnlySongEmptiesTheQueue() {
        val queue = queue("a")
        assertNull(queue.remove(queue.keyOf("a")))
        assertNull(queue.playing)
        assertEquals(-1, queue.state.value.currentIndex)
    }

    // select, next, previous, ended

    @Test
    fun selectJumpsToASong() {
        val queue = queue()
        assertEquals("d", queue.select(queue.keyOf("d"))?.track?.title)
        assertEquals("d", queue.playing)
        assertNull(queue.select(999))
        assertEquals("d", queue.playing)
    }

    @Test
    fun nextAndPreviousStopAtTheEnds() {
        val queue = queue("abc")
        assertFalse(queue.state.value.hasPrevious)
        assertNull(queue.previous())
        assertEquals("b", queue.next()?.track?.title)
        assertEquals("c", queue.next()?.track?.title)
        assertFalse(queue.state.value.hasNext)
        assertNull(queue.next())
        assertEquals("c", queue.playing)
        assertEquals("b", queue.previous()?.track?.title)
    }

    @Test
    fun repeatAllWrapsAround() {
        val queue = queue("abc", start = 2)
        queue.setRepeat(RepeatMode.ALL)
        assertTrue(queue.state.value.hasNext)
        assertEquals("a", queue.next()?.track?.title)
        assertEquals("c", queue.previous()?.track?.title)
        assertEquals("a", queue.onTrackEnded()?.track?.title)

        val single = queue("z")
        single.setRepeat(RepeatMode.ALL)
        assertEquals("z", single.onTrackEnded()?.track?.title)
    }

    @Test
    fun repeatOneReplaysButTheButtonsStillMove() {
        val queue = queue("abc", start = 1)
        queue.setRepeat(RepeatMode.ONE)
        assertEquals("b", queue.onTrackEnded()?.track?.title)
        assertEquals("c", queue.next()?.track?.title)
        assertNull(queue.next()) // end of queue: repeat-one does not wrap
        assertEquals("c", queue.onTrackEnded()?.track?.title)
    }

    @Test
    fun endedMovesOnAndStopsAtTheEndWithRepeatOff() {
        val queue = queue("ab")
        assertEquals("b", queue.onTrackEnded()?.track?.title)
        assertNull(queue.onTrackEnded())
        assertEquals("b", queue.playing)
    }

    @Test
    fun repeatButtonCyclesOffAllOne() {
        val queue = queue()
        val seen =
            List(4) {
                queue.cycleRepeat()
                queue.state.value.repeat
            }
        assertEquals(listOf(RepeatMode.ALL, RepeatMode.ONE, RepeatMode.OFF, RepeatMode.ALL), seen)
    }

    // shuffle

    @Test
    fun shuffleKeepsTheCurrentSongFirstAndEverySongOnce() {
        val queue = queue("abcdefghij", start = 4)
        queue.toggleShuffle()
        assertTrue(queue.state.value.shuffled)
        assertEquals("e", queue.playing)
        assertEquals(0, queue.state.value.currentIndex)
        assertEquals('e', queue.order.first())
        assertEquals("abcdefghij", queue.order.toList().sorted().joinToString(""))
        assertTrue("actually shuffled", queue.order != "eabcdfghij")
    }

    @Test
    fun turningShuffleOffRestoresTheOrderAroundTheCurrentSong() {
        val queue = queue(start = 1)
        queue.setShuffle(true)
        queue.next()
        val playing = queue.playing
        queue.setShuffle(false)
        assertEquals("abcde", queue.order)
        assertEquals(playing, queue.playing)
        queue.setShuffle(false) // already off: nothing changes
        assertEquals("abcde", queue.order)
    }

    @Test
    fun changesMadeWhileShuffledSurviveTurningItOff() {
        val queue = queue(start = 0)
        queue.setShuffle(true)
        queue.playNext(tracks("x"))
        queue.add(tracks("y"))
        queue.remove(queue.keyOf("c"))
        assertEquals("x", queue.state.value.entries[1].track.title)
        assertEquals("y", queue.state.value.entries.last().track.title)
        queue.move(1, 2) // a drag changes only the shuffled order
        queue.setShuffle(false)
        assertEquals("axbdey", queue.order)
    }

    @Test
    fun aNewQueueIsShuffledWhileShuffleIsOn() {
        val queue = QueueManager(Random(3))
        queue.setShuffle(true)
        assertTrue(queue.state.value.shuffled)
        queue.setQueue(tracks("abcdefgh"), startIndex = 3)
        assertEquals("d", queue.playing)
        assertEquals('d', queue.order.first())
        queue.setShuffle(false)
        assertEquals("abcdefgh", queue.order)
        assertEquals(3, queue.state.value.currentIndex)
    }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import app.yumadesktop.library.savedTrack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueFillerTest {
    private val player = PlayerController(FakeStreams(), { FakeEngine() })
    private val filler = QueueFiller(player)

    @After
    fun tearDown() {
        filler.close()
        player.close()
    }

    private fun queued() = player.queue.state.value.entries.map { it.track.id }

    private fun parts(vararg groups: List<String>) = flow { groups.forEach { group -> emit(group.map { savedTrack(it) }) } }

    @Test
    fun playsTheFirstPartAndAddsTheRest() =
        runBlocking {
            filler.play(parts(emptyList(), listOf("a", "b"), listOf("c"), listOf("d")), startIndex = 1).join()
            assertEquals(listOf("a", "b", "c", "d"), queued())
            assertEquals("b", player.queue.state.value.current?.track?.id)
        }

    @Test
    fun stopsAddingOnceSomethingElsePlays() =
        runBlocking<Unit> {
            val gate = CompletableDeferred<Unit>()
            val first = CompletableDeferred<Unit>()
            val job =
                filler.play(
                    flow {
                        emit(listOf(savedTrack("a")))
                        first.complete(Unit)
                        gate.await()
                        emit(listOf(savedTrack("late")))
                    },
                )
            withTimeout(5_000) { first.await() }
            player.play(listOf(savedTrack("other")))
            gate.complete(Unit)
            withTimeout(5_000) { job.join() }
            assertEquals(listOf("other"), queued())
        }

    @Test
    fun doesNotTakeOverWhenTheFirstPartComesTooLate() =
        runBlocking<Unit> {
            val gate = CompletableDeferred<Unit>()
            var nothing = false
            val job =
                filler.play(
                    flow {
                        gate.await()
                        emit(listOf(savedTrack("slow")))
                    },
                    onNothing = { nothing = true },
                )
            player.play(listOf(savedTrack("chosen")))
            gate.complete(Unit)
            withTimeout(5_000) { job.join() }
            assertEquals(listOf("chosen"), queued())
            assertTrue(!nothing)
        }

    @Test
    fun saysWhenThereWasNothingToPlay() =
        runBlocking<Unit> {
            var nothing = false
            filler.play(parts(emptyList()), onNothing = { nothing = true }).join()
            assertTrue(nothing)
            assertEquals(emptyList<String>(), queued())
        }

    @Test
    fun addingAndPlayingNext() {
        player.addToQueue(listOf(savedTrack("a"))) // nothing queued: it plays
        player.addToQueue(listOf(savedTrack("c")))
        player.playNext(listOf(savedTrack("b")))
        assertEquals(listOf("a", "b", "c"), queued())
    }
}

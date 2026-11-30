/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import app.yumadesktop.library.ContentFilter
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class BlockedArtistEvictorTest {
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val filter = MutableStateFlow(ContentFilter())
    private val evictor = BlockedArtistEvictor(player, filter)

    @After
    fun tearDown() {
        evictor.close()
        player.close()
    }

    private val queued get() = player.queue.state.value.entries.map { it.track.id }

    private val playing get() = player.queue.state.value.current?.track?.id

    @Test
    fun blockingTakesTheArtistsSongsOutAndMovesOn() {
        player.play(testTracks("abcd"), 1)
        waitFor("playing b") { engine.loads.lastOrNull()?.id == "b" }

        filter.value = ContentFilter(blockedArtistNames = setOf("artist b", "artist c"))

        waitFor("playing d") { engine.loads.lastOrNull()?.id == "d" }
        assertEquals(listOf("a", "d"), queued)
        assertEquals("d", playing)
        assertEquals("c is skipped, never loaded", listOf("b", "d"), engine.loads.map { it.id })
    }

    @Test
    fun songsAddedLaterAreTakenOutToo() {
        filter.value = ContentFilter(blockedArtistNames = setOf("artist b"))
        player.play(testTracks("abc"), 0)
        waitFor("b gone") { queued == listOf("a", "c") }
        assertEquals("a", playing)
    }

    @Test
    fun blockingEveryQueuedSongStopsPlaying() {
        player.play(testTracks("ab"), 0)
        waitFor("playing") { player.state.value.status == PlaybackStatus.PLAYING }
        filter.value = ContentFilter(blockedArtistNames = setOf("artist a", "artist b"))
        waitFor("empty") { queued.isEmpty() }
        waitFor("stopped") { player.state.value.status == PlaybackStatus.IDLE }
    }
}

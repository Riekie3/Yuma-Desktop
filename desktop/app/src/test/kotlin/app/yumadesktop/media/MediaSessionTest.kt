/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.media

import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.PlayerState
import app.yumadesktop.player.QueueManager
import app.yumadesktop.player.RepeatMode
import app.yumadesktop.player.Track
import app.yumadesktop.player.testTracks
import app.yumadesktop.player.waitFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class MediaSessionTest {
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val session = MediaSession(player)
    private val shown = CopyOnWriteArrayList<MediaInfo>()
    private var closed = false

    private val controls =
        object : SystemMediaControls {
            override fun update(info: MediaInfo) {
                shown += info
            }

            override fun close() {
                closed = true
            }
        }

    @After
    fun tearDown() {
        session.close()
        player.close()
    }

    private fun awaitShown(check: (MediaInfo) -> Boolean) = waitFor("shown, have ${shown.lastOrNull()}") { shown.lastOrNull()?.let(check) == true }

    @Test
    fun windowsFollowsThePlayer() {
        session.attach(controls)
        awaitShown { it == MediaInfo() } // nothing playing: closed
        val song = Track("a", "Hello", "Adele", thumbnailUrl = "https://lh3.googleusercontent.com/x=w60-h60-l90-rj")
        player.play(listOf(song) + testTracks("b"))
        awaitShown { it.status == MediaStatus.PLAYING && it.title == "Hello" }
        val info = shown.last()
        assertEquals("Adele", info.artist)
        assertEquals("cover asked at 300 px", "https://lh3.googleusercontent.com/x=w300-h300-l90-rj", info.thumbnailUrl)
        assertTrue(info.canPrevious)
        assertTrue(info.canNext)

        player.pause()
        awaitShown { it.status == MediaStatus.PAUSED }
        player.next()
        awaitShown { it.title == "Song b" && !it.canNext && it.status == MediaStatus.PLAYING }
        // "Playing" is also shown while the song loads; it can only end once it is loaded.
        // (The first song may have been skipped before it loaded, so the count is not fixed.)
        waitFor("b loaded") { engine.loads.lastOrNull()?.id == "b" }
        engine.finish()
        awaitShown { it.status == MediaStatus.STOPPED }
        player.queue.clear()
        awaitShown { it == MediaInfo() }

        session.close()
        assertTrue("controls released", closed)
    }

    @Test
    fun buttonsDriveThePlayer() {
        session.attach(controls)
        player.play(testTracks("abc"))
        waitFor("playing") { player.state.value.status == PlaybackStatus.PLAYING }

        session.onButton(MediaButton.PLAY) // already playing: nothing changes
        assertTrue(player.state.value.showsPause)
        session.onButton(MediaButton.PAUSE)
        waitFor("paused") { player.state.value.status == PlaybackStatus.PAUSED }
        session.onButton(MediaButton.PAUSE) // already paused
        assertFalse(player.state.value.showsPause)
        session.onButton(MediaButton.PLAY)
        waitFor("playing") { player.state.value.status == PlaybackStatus.PLAYING }
        session.onButton(MediaButton.PLAY_PAUSE)
        waitFor("paused by toggle") { player.state.value.status == PlaybackStatus.PAUSED }
        session.onButton(MediaButton.PLAY_PAUSE)

        session.onButton(MediaButton.NEXT)
        waitFor("b") { engine.loads.lastOrNull()?.id == "b" }
        session.onButton(MediaButton.PREVIOUS)
        waitFor("a") { engine.loads.lastOrNull()?.id == "a" }
        waitFor("playing a") { player.state.value.status == PlaybackStatus.PLAYING }
        session.onButton(MediaButton.STOP)
        waitFor("stop pauses") { player.state.value.status == PlaybackStatus.PAUSED }
    }

    @Test
    fun statusMapping() {
        val songs = QueueManager().apply { setQueue(testTracks("ab"), 1) }.state.value
        fun status(state: PlayerState) = MediaSession.info(state, songs).status
        assertEquals(MediaStatus.PLAYING, status(PlayerState(PlaybackStatus.LOADING, playRequested = true)))
        assertEquals(MediaStatus.PAUSED, status(PlayerState(PlaybackStatus.LOADING, playRequested = false)))
        assertEquals(MediaStatus.PLAYING, status(PlayerState(PlaybackStatus.BUFFERING, playRequested = true)))
        assertEquals(MediaStatus.STOPPED, status(PlayerState(PlaybackStatus.ENDED, playRequested = false)))
        assertEquals("a failed song: Play retries", MediaStatus.PAUSED, status(PlayerState(PlaybackStatus.IDLE)))
        val info = MediaSession.info(PlayerState(PlaybackStatus.PLAYING, true), songs)
        assertFalse("last song, repeat off", info.canNext)
        val looping = QueueManager().apply {
            setQueue(testTracks("ab"), 1)
            setRepeat(RepeatMode.ALL)
        }.state.value
        assertTrue(MediaSession.info(PlayerState(PlaybackStatus.PLAYING, true), looping).canNext)
        assertNull("no cover", info.thumbnailUrl)
    }

    @Test
    fun windowsButtonCodes() {
        assertEquals(MediaButton.PLAY, WindowsMediaControls.buttonFor(0))
        assertEquals(MediaButton.PAUSE, WindowsMediaControls.buttonFor(1))
        assertEquals(MediaButton.STOP, WindowsMediaControls.buttonFor(2))
        assertEquals(MediaButton.NEXT, WindowsMediaControls.buttonFor(6))
        assertEquals(MediaButton.PREVIOUS, WindowsMediaControls.buttonFor(7))
        assertNull("record, rewind etc. are not used", WindowsMediaControls.buttonFor(3))
    }

    @Test
    fun guidsAreLaidOutLikeWindows() {
        // {00000000-0000-0000-C000-000000000046} is IUnknown: bytes 8.. are C0 00 00 00 00 00 00 46.
        val iid = guid("12345678-9abc-def0-c000-000000000046")
        assertEquals(listOf(0x78, 0x56, 0x34, 0x12, 0xbc, 0x9a, 0xf0, 0xde, 0xc0, 0, 0, 0, 0, 0, 0, 0x46),
            iid.getByteArray(0, 16).map { it.toInt() and 0xff })
        assertTrue(iid.sameGuid(guid("12345678-9ABC-DEF0-C000-000000000046")))
    }
}

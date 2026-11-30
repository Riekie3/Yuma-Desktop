/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.library

import app.yumadesktop.history.DatabaseHistoryStore
import app.yumadesktop.history.HistoryRecorder
import app.yumadesktop.history.HistorySettings
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.waitFor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Likes and plays in a real database, across a restart. */
class LikesAndHistoryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val song = savedTrack("abc", "Hello", "Adele")

    @Test
    fun aLikeStaysAfterARestartAndCanBeRemoved() =
        runBlocking {
            TestLibrary(temp.root).use {
                it.library.likes.toggle(song).join()
                assertEquals(setOf("abc"), it.library.likes.likedIds.first { ids -> ids.isNotEmpty() })
            }
            TestLibrary(temp.root).use {
                val saved = it.database.getSongById("abc")!!
                assertTrue(saved.song.liked)
                assertTrue(saved.song.likedDate != null && saved.song.inLibrary != null)
                assertEquals(listOf("Adele"), saved.artists.map { artist -> artist.name })
                assertEquals(song, saved.toTrack())

                it.library.likes.toggle(song).join()
                val after = it.database.getSongById("abc")!!.song
                assertFalse(after.liked)
                assertTrue("removing a like keeps the song in the library", after.inLibrary != null)
            }
        }

    @Test
    fun aPlayFromThePlayerIsInTheHistoryAfterARestart() {
        TestLibrary(temp.root).use {
            val engine = FakeEngine()
            PlayerController(FakeStreams(), { engine }).use { player ->
                val recorder =
                    HistoryRecorder(player.state, DatabaseHistoryStore(it.database), MutableStateFlow(HistorySettings(afterMs = 50)))
                player.play(listOf(song))
                waitFor("playing") { engine.loads.size == 1 }
                waitFor("saved") { runBlocking { it.library.history.events.first().isNotEmpty() } }
                Thread.sleep(100)
                recorder.close()
            }
        }
        TestLibrary(temp.root).use {
            runBlocking {
                val plays = it.library.history.events.first()
                assertEquals(listOf("Hello"), plays.map { play -> play.song.song.title })
                assertTrue("the whole play was saved: ${plays[0].event.playTime}", plays[0].event.playTime >= 100)
                assertEquals(plays[0].event.playTime, it.database.getSongById("abc")!!.song.totalPlayTime)

                it.library.history.remove(plays[0].event.id).join()
                assertEquals(0, it.library.history.events.first().size)
                assertTrue("the song stays", it.database.getSongById("abc") != null)
            }
        }
    }
}

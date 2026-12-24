package app.yumadesktop.library

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DislikesTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val song = savedTrack("abc", "Hello", "Adele")

    private fun withLibrary(block: suspend CoroutineScope.(Library, MusicDatabase, Notices) -> Unit) {
        val settings = SettingsStore(File(temp.root, "settings.preferences_pb"))
        val database = MusicDatabase.open(File(temp.root, "db"))
        val notices = Notices()
        val library = Library(database, settings, notices)
        try {
            runBlocking { withTimeout(10_000) { block(library, database, notices) } }
        } finally {
            library.close()
            database.close()
            runBlocking { settings.close() }
        }
    }

    @Test
    fun aDislikeRemovesTheLikeStaysAfterARestartAndUndoPutsBoth() {
        withLibrary { library, database, notices ->
            library.likes.toggle(song).join()
            val message = async(start = CoroutineStart.UNDISPATCHED) { notices.messages.first() }
            library.dislikes.toggle(song).join()
            assertEquals(setOf("abc"), library.dislikes.ids.first { it.isNotEmpty() })
            assertFalse(database.getSongById("abc")!!.song.liked)

            (message.await() as Notice.Disliked).undo()
            library.dislikes.ids.first { it.isEmpty() }
            database.likedSongIds().first { it == listOf("abc") }
        }
        withLibrary { library, _, _ -> library.dislikes.toggle(song).join() }
        withLibrary { library, _, _ -> assertEquals(setOf("abc"), library.dislikes.ids.first { it.isNotEmpty() }) }
    }

    @Test
    fun likingADislikedSongTakesTheDislikeAway() {
        withLibrary { library, database, _ ->
            library.dislikes.toggle(song).join()
            library.likes.toggle(song).join()
            library.dislikes.ids.first { it.isEmpty() }
            assertTrue(database.getSongById("abc")!!.song.liked)
        }
    }
}

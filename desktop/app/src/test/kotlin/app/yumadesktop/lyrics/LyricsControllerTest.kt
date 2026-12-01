/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.lyrics

import app.yumadesktop.data.db.entities.LyricsEntity.Companion.LYRICS_NOT_FOUND
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.player.Track
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** Task 6.2: where the lyrics screen gets its words. */
class LyricsControllerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }

    /** Every question to the providers: the song, and whether it asked to ask again. */
    private val asked = CopyOnWriteArrayList<Pair<String, Boolean>>()
    private val controllers = mutableListOf<LyricsController>()

    @Volatile
    private var answer: () -> String = { "[00:01.00]Hello\n[00:05.00]It is me" }

    private fun controller(kept: Int = 30) =
        LyricsController(
            saved.database,
            { song, again ->
                asked += song.id to again
                answer()
            },
            kept = kept,
        ).also { controllers += it }

    @After
    fun tearDown() {
        controllers.forEach { it.close() }
        saved.close()
    }

    private suspend fun LyricsController.loaded(track: Track) =
        withTimeout(10_000) { lyrics(track).first { it != SongLyrics.Loading } }

    private suspend fun stored(id: String) = saved.database.getLyricsById(id)?.lyrics

    private fun words(lyrics: SongLyrics) = (lyrics as SongLyrics.Found).lines.map { it.text }

    @Test
    fun foundLyricsAreSavedAndNotAskedForAgain() =
        runBlocking {
            val track = savedTrack("a")
            val shown = controller().loaded(track) as SongLyrics.Found
            assertTrue(shown.synced)
            assertEquals(listOf("Hello", "It is me"), words(shown).filter { it.isNotEmpty() })
            assertTrue(stored("a")!!.contains("It is me"))

            // After a restart they come from the database.
            assertEquals(words(shown), words(controller().loaded(track)))
            assertEquals(listOf("a" to false), asked.toList())
        }

    @Test
    fun findingNothingIsNotSaved() =
        runBlocking {
            answer = { LYRICS_NOT_FOUND }
            val first = controller()
            assertEquals(SongLyrics.NotFound, first.loaded(savedTrack("a")))
            assertEquals("the same answer in this run", SongLyrics.NotFound, first.loaded(savedTrack("a")))
            assertNull(stored("a"))
            assertEquals(1, asked.size)

            // The next run tries again.
            answer = { "Words" }
            assertEquals(listOf("Words"), words(controller().loaded(savedTrack("a"))))
        }

    @Test
    fun searchingAgainAsksAfreshAndKeepsTheOldWordsIfNothingComes() =
        runBlocking {
            val lyrics = controller()
            val track = savedTrack("a")
            val before = words(lyrics.loaded(track))

            answer = { throw IOException("offline") }
            lyrics.searchAgain(track)
            assertEquals(before, words(lyrics.loaded(track)))

            answer = { "New words" }
            lyrics.searchAgain(track)
            assertEquals(listOf("New words"), words(lyrics.loaded(track)))
            assertEquals("New words", stored("a"))
            assertEquals(listOf("a" to false, "a" to true, "a" to true), asked.toList())
        }

    @Test
    fun aFailureIsShownAsNothingFound() =
        runBlocking {
            answer = { throw IOException("offline") }
            assertEquals(SongLyrics.NotFound, controller().loaded(savedTrack("a")))
        }

    @Test
    fun onlyTheLastSongsStayInMemory() =
        runBlocking {
            answer = { LYRICS_NOT_FOUND }
            val lyrics = controller(kept = 2)
            listOf("a", "b", "c", "c", "b", "a").forEach { lyrics.loaded(savedTrack(it)) }
            assertEquals(listOf("a", "b", "c", "a"), asked.map { it.first })
        }

    @Test
    fun everyKindOfAnswerBecomesLines() {
        val ttml =
            """<tt xmlns="http://www.w3.org/ns/ttml"><body><div><p begin="1.0" end="2.0">Timed line</p></div></body></tt>"""
        assertTrue((parseSongLyrics(ttml) as SongLyrics.Found).synced)
        assertTrue((parseSongLyrics("[00:01.00]Timed") as SongLyrics.Found).synced)
        val plain = parseSongLyrics("One\n\nTwo") as SongLyrics.Found
        assertEquals(false, plain.synced)
        assertTrue(plain.lines.all { it.time < 0 })
        assertEquals(SongLyrics.NotFound, parseSongLyrics("  \n "))
        assertEquals(SongLyrics.NotFound, parseSongLyrics(LYRICS_NOT_FOUND))
    }

    @Test
    fun noLineIsLitBeforeTheFirstOneStarts() {
        val lines = LrcParser.parseLyrics("[00:02.00]One\n[00:04.00]Two")
        assertEquals(-1, app.yumadesktop.ui.lyrics.currentLine(lines, 0))
        assertEquals("a little early, as on Android", 0, app.yumadesktop.ui.lyrics.currentLine(lines, 1_800))
        assertEquals(1, app.yumadesktop.ui.lyrics.currentLine(lines, 10_000))
        assertEquals(-1, app.yumadesktop.ui.lyrics.currentLine(emptyList(), 0))
    }
}

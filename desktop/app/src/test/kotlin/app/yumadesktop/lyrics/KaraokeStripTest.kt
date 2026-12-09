package app.yumadesktop.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The line picking of the lyrics strip (task 10.1). Word times are in seconds, line times in ms. */
class KaraokeStripTest {
    private fun word(
        text: String,
        start: Double,
        end: Double,
        background: Boolean = false,
    ) = WordTimestamp(text, start, end, background)

    private val lines =
        listOf(
            LyricsEntry(
                time = 1_000,
                text = "Hello from here",
                words = listOf(word("Hello ", 1.0, 1.5), word("from ", 1.5, 2.0), word("here", 2.0, 2.5), word("(ooh)", 1.2, 2.0, background = true)),
            ),
            LyricsEntry(time = 5_000, text = "Second line"),
            LyricsEntry(time = 9_000, text = "Last line"),
        )

    @Test
    fun noLinesGiveNoStrip() = assertNull(karaokeView(emptyList(), 0))

    @Test
    fun beforeTheFirstLineItIsShownAsNext() {
        val view = karaokeView(lines, 0)!!
        assertTrue(view.current.isEmpty())
        assertEquals("Hello from here", view.next)
    }

    @Test
    fun wordsLightUpOneByOneAndBackgroundVoicesAreLeftOut() {
        val view = karaokeView(lines, 1_600)!!
        assertEquals(listOf("Hello ", "from ", "here"), view.current.map { it.text })
        assertEquals(listOf(true, true, false), view.current.map { it.lit })
        assertEquals("Second line", view.next)
    }

    @Test
    fun aLineWithoutWordTimesIsLitWhole() {
        val view = karaokeView(lines, 5_500)!!
        assertEquals(listOf(KaraokeWord("Second line", true)), view.current)
        assertEquals("Last line", view.next)
    }

    @Test
    fun theLastLineHasNoNext() = assertNull(karaokeView(lines, 9_500)!!.next)
}

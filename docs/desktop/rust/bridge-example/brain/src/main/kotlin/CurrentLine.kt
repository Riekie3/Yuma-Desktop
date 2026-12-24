/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.lyrics
import app.yumadesktop.lyrics.LocalLyrics
import app.yumadesktop.lyrics.LrcParser
import app.yumadesktop.lyrics.LyricsEntry
import app.yumadesktop.lyrics.LyricsTranslation
import app.yumadesktop.lyrics.SongLyrics

/** The line being sung at [position], or -1 before the first one starts. */
internal fun currentLine(
    lines: List<LyricsEntry>,
    position: Long,
): Int {
    val index = LrcParser.findCurrentLineIndex(lines, position)
    // The parser answers 0 also while the first line has not started.
    return if (index == 0 && lines[0].time >= position + LineLeadMs) -1 else index
}

/** A line lights up this long before its time, as on Android. */
private const val LineLeadMs = 300L


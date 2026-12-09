/*
 * Yuma Desktop (2026) | Idea from the Android app's inline karaoke strip (YumaPlayer 1.2.0-RC.4),
 * written fresh for the desktop.
 * GPL-3.0 License
 */

package app.yumadesktop.lyrics

import app.yumadesktop.ui.lyrics.currentLine

/** One word of the line being sung; [lit] once its time has come. */
data class KaraokeWord(
    val text: String,
    val lit: Boolean,
)

/** What the strip shows: the line being sung, word by word, and the line after it. */
data class KaraokeView(
    val current: List<KaraokeWord>,
    val next: String?,
)

/**
 * The two lines of the strip at [positionMs], or null when there is nothing worth showing (no
 * lines). Before the first line starts, the strip already shows it as "next".
 * Words are lit one by one when the lyrics are word-synced; otherwise the whole line is lit.
 */
fun karaokeView(
    lines: List<LyricsEntry>,
    positionMs: Long,
): KaraokeView? {
    if (lines.isEmpty()) return null
    val index = currentLine(lines, positionMs)
    val following = lines.getOrNull(index + 1)?.text?.takeIf { it.isNotBlank() }
    if (index < 0) return KaraokeView(emptyList(), following)
    val line = lines[index]
    val seconds = positionMs / 1000.0
    val words =
        line.words
            ?.filterNot { it.isBackground }
            ?.takeIf { it.isNotEmpty() }
            ?.map { KaraokeWord(it.text, seconds >= it.startTime) }
            ?: listOf(KaraokeWord(line.text, lit = true))
    return KaraokeView(words, following)
}

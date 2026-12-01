/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.lyrics.language

import androidx.datastore.preferences.core.Preferences
import app.yumadesktop.lyrics.LyricsEntry
import app.yumadesktop.platform.Log
import app.yumadesktop.settings.LyricsRomanizeChineseKey
import app.yumadesktop.settings.LyricsRomanizeHindiKey
import app.yumadesktop.settings.LyricsRomanizeJapaneseKey
import app.yumadesktop.settings.LyricsRomanizeKoreanKey
import app.yumadesktop.settings.LyricsRomanizeOtherLanguagesKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** Which languages the settings want in Latin letters. */
fun Preferences.romanizationPreferences(): LyricsRomanizationPreferences =
    LyricsRomanizationPreferences(
        romanizeJapanese = this[LyricsRomanizeJapaneseKey] ?: true,
        romanizeKorean = this[LyricsRomanizeKoreanKey] ?: true,
        romanizeChinese = this[LyricsRomanizeChineseKey] ?: true,
        romanizeHindi = this[LyricsRomanizeHindiKey] ?: true,
        romanizeOther = this[LyricsRomanizeOtherLanguagesKey] ?: true,
    )

/**
 * The Latin-letter reading of each of [lines] that has one, by its place in the list. What the
 * provider sent comes first; the rest is worked out here.
 */
suspend fun romanizeLines(
    lines: List<LyricsEntry>,
    preferences: LyricsRomanizationPreferences,
): Map<Int, String> {
    if (!preferences.isEnabled) return emptyMap()
    // A Japanese line can be all kanji, which on its own looks Chinese.
    val japanese = lines.any { Romanizer.looksJapanese(it.text) }
    val found = HashMap<Int, String>()
    lines.forEachIndexed { index, line ->
        coroutineContext.ensureActive()
        if (line.isInstrumental || line.text.isBlank()) return@forEachIndexed
        val reading =
            try {
                Romanizer.providedRomanizedTextForEntry(line, preferences)
                    ?: if (japanese && Romanizer.isChinese(line.text)) {
                        if (preferences.romanizeJapanese) {
                            Romanizer.romanizeJapanese(line.text).trim().takeUnless { it == line.text.trim() }
                        } else {
                            null
                        }
                    } else {
                        Romanizer.romanizeLyricsLine(line.text, preferences)
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // The message could hold the words; only the kind is logged.
                Log.w("lyrics", "A line could not be written in Latin letters (${e.javaClass.simpleName})")
                null
            }
        if (!reading.isNullOrBlank()) found[index] = reading
    }
    return found
}

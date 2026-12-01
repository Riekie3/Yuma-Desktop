/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.lyrics.language

import app.yumadesktop.lyrics.LyricsEntry
import app.yumadesktop.settings.LyricsRomanizeJapaneseKey
import app.yumadesktop.settings.LyricsRomanizeKoreanKey
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Task 6.4: other scripts in Latin letters. */
class RomanizerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val all = LyricsRomanizationPreferences()

    private fun latin(
        text: String,
        preferences: LyricsRomanizationPreferences = all,
    ) = runBlocking { Romanizer.romanizeLyricsLine(text, preferences) }

    private fun lines(
        vararg texts: String,
        preferences: LyricsRomanizationPreferences = all,
    ) = runBlocking { romanizeLines(texts.map { LyricsEntry(0, it) }, preferences) }

    @Test
    fun japanese() {
        val greeting = latin("こんにちは世界")!!
        assertTrue(greeting, greeting.startsWith("konnichi") && greeting.endsWith("sekai"))
        // A doubled consonant.
        assertEquals("matte", latin("待って")!!.replace(" ", ""))
        assertEquals("kyou", latin("キョウ"))
    }

    @Test
    fun korean() {
        assertEquals("annyeonghaseyo", latin("안녕하세요"))
    }

    @Test
    fun chineseHindiAndOthersUseWindows() {
        assertEquals("wo ai ni", latin("我爱你"))
        assertEquals("tuma hi ho", latin("तुम ही हो"))
        assertEquals("Privet", latin("Привет"))
    }

    @Test
    fun aLongLineIsNotCutShort() {
        val result = WindowsTransliterator.toLatin("爱".repeat(500))!!
        assertEquals(500, result.trim().split(Regex("\\s+")).size)
    }

    @Test
    fun latinWordsGetNothing() {
        assertNull(latin("Hello, it's me"))
        assertNull(latin("¿Dónde está?"))
        assertNull(latin("   "))
    }

    @Test
    fun eachLanguageCanBeSwitchedOff() {
        assertNull(latin("こんにちは", all.copy(romanizeJapanese = false, romanizeOther = false)))
        assertNull(latin("안녕", all.copy(romanizeKorean = false)))
        assertNull(latin("我爱你", all.copy(romanizeChinese = false)))
        assertNull(latin("तुम", all.copy(romanizeHindi = false)))
        assertNull(latin("Привет", all.copy(romanizeOther = false)))
        val nothing = LyricsRomanizationPreferences(false, false, false, false, false)
        assertFalse(nothing.isEnabled)
        assertTrue(lines("안녕", "我爱你", preferences = nothing).isEmpty())
    }

    @Test
    fun aKanjiOnlyLineOfAJapaneseSongIsReadAsJapanese() {
        assertEquals("unmei", lines("君の名は", "運命")[1])
        assertNull(lines("君の名は", "運命", preferences = all.copy(romanizeJapanese = false))[1])
        // Without any kana the song is taken to be Chinese.
        assertEquals("yun ming", lines("运命")[0])
    }

    @Test
    fun whatTheProviderSentComesFirst() {
        val line = LyricsEntry(0, "안녕", providerRomanizedText = "an  nyeong!", providerRomanizedLanguage = "ko-Latn")
        assertEquals(mapOf(0 to "an nyeong!"), runBlocking { romanizeLines(listOf(line), all) })
        assertTrue(runBlocking { romanizeLines(listOf(line), all.copy(romanizeKorean = false)) }.isEmpty())
    }

    @Test
    fun linesWithoutWordsAreLeftAlone() {
        val found = lines("", "안녕", "La la")
        assertEquals(setOf(1), found.keys)
    }

    /** Upstream's `LyricsPrefsTest`: everything is on until switched off. */
    @Test
    fun theSettingsDefaultToOnAndFollowChanges() =
        runBlocking {
            val settings = SettingsStore(File(temp.root, "settings.preferences_pb"))
            var seen = settings.get()
            assertEquals(all, seen)
            settings.set(LyricsRomanizeJapaneseKey, false)
            settings.set(LyricsRomanizeKoreanKey, false)
            seen = settings.get()
            assertEquals(all.copy(romanizeJapanese = false, romanizeKorean = false), seen)
            assertTrue(seen.isEnabled)
            settings.close()
        }

    private suspend fun SettingsStore.get() = data.first().romanizationPreferences()
}

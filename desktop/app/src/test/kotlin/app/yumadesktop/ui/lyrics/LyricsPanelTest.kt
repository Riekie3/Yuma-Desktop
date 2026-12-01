/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.lyrics

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.data.db.entities.LyricsEntity.Companion.LYRICS_NOT_FOUND
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.lyrics.LyricsController
import app.yumadesktop.lyrics.LyricsPreloader
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.LyricsRomanizeJapaneseKey
import app.yumadesktop.settings.TranslatorTargetLangKey
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.ShellState
import app.yumadesktop.ui.shell.handleShortcut
import app.yumadesktop.ui.theme.ThemeSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import javax.imageio.ImageIO

/** Task 6.2: the lyrics next to the playing song. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class LyricsPanelTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val navigator = Navigator()
    private val shell = ShellState()
    private val askedAgain = CopyOnWriteArrayList<Boolean>()
    private val askedToTranslate = CopyOnWriteArrayList<String>()

    @Volatile
    private var translatorBroken = false

    /** Forty lines, five seconds apart, the first at 1 s. */
    private val timed =
        (0 until 40).joinToString("\n") { index ->
            val seconds = 1 + index * 5
            String.format(Locale.ROOT, "[%02d:%02d.00]Words of line number %d", seconds / 60, seconds % 60, index + 1)
        }

    @Volatile
    private var answer = timed

    private val lyrics by lazy {
        LyricsController(
            saved.database,
            { _, again ->
                askedAgain += again
                answer
            },
            settings = saved.settings,
            translate = { lines, target, _ ->
                askedToTranslate += target
                if (translatorBroken) throw IOException("offline")
                lines.mapIndexedNotNull { index, text -> if (text.isBlank()) null else index to "In $target: $text" }.toMap()
            },
        )
    }

    @After
    fun tearDown() {
        lyrics.close()
        player.close()
        saved.close()
    }

    private fun window(
        width: Int = 1400,
        height: Int = 860,
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = width, height = height) {
        setContent {
            AppContent(ThemeSettings(DarkMode.OFF), navigator, player = player, shell = shell, library = saved.library, lyrics = lyrics)
        }
        player.play(listOf(Track(id = "song", title = "A Long Song", artists = "The Examples", durationSeconds = 205)), 0)
        waitUntil("playing", 10_000) { engine.loads.isNotEmpty() }
        ctrlL()
        waitFor("full-player")
        block()
    }

    private fun ComposeUiTest.ctrlL() =
        runOnIdle {
            val event = KeyEvent(key = Key.L, type = KeyEventType.KeyDown, isCtrlPressed = true)
            assertTrue(handleShortcut(event, navigator, player = player, shell = shell))
        }

    private fun ComposeUiTest.waitFor(tag: String) =
        waitUntil(tag, 10_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.waitGone(tag: String) =
        waitUntil("no $tag", 10_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty() }

    /** The song reaches [ms]. */
    private fun ComposeUiTest.at(ms: Long) {
        engine.positionMs.value = ms
        waitUntil("position $ms", 10_000) { player.positionMs.value == ms }
        waitForIdle()
    }

    private fun ComposeUiTest.waitLit(index: Int) {
        waitUntil("line $index lit", 10_000) {
            onAllNodes(hasTestTag("lyrics-line-$index") and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
        onAllNodes(isSelected() and hasAnyAncestor(hasTestTag("lyrics-list"))).assertCountEquals(1)
    }

    /** The mouse wheel over the words. */
    private fun ComposeUiTest.wheel(notches: Float) =
        onNodeWithTag("lyrics-list").performMouseInput {
            moveTo(center)
            scroll(notches)
        }

    private fun ComposeUiTest.bounds(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /** A reading is part of its line, so it is only found in the unmerged tree. */
    private fun ComposeUiTest.latinLines(index: Int) =
        onAllNodesWithTag("lyrics-latin-$index", useUnmergedTree = true).fetchSemanticsNodes().size

    private fun ComposeUiTest.translatedLines(index: Int) =
        onAllNodesWithTag("lyrics-translation-$index", useUnmergedTree = true).fetchSemanticsNodes().size

    /** How far down the list [index] sits: 0 at the top, 1 at the bottom. */
    private fun ComposeUiTest.place(index: Int): Float {
        val list = bounds("lyrics-list")
        return (bounds("lyrics-line-$index").top - list.top) / list.height
    }

    private fun ComposeUiTest.waitPlacedAThirdDown(index: Int) {
        waitUntil("line $index a third down", 10_000) {
            onAllNodesWithTag("lyrics-line-$index").fetchSemanticsNodes().isNotEmpty() && place(index) in 0.25f..0.42f
        }
    }

    private fun ComposeUiTest.screenshot(name: String) {
        File("build/screenshots").mkdirs()
        waitForIdle()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/screenshots/$name.png"))
    }

    @Test
    fun theLineBeingSungLightsUpAndTheListFollowsIt() =
        window {
            waitFor("lyrics-line-0")
            at(0)
            onAllNodes(isSelected() and hasAnyAncestor(hasTestTag("lyrics-list"))).assertCountEquals(0)
            at(1_000)
            waitLit(0)
            at(11_200)
            waitLit(2)
            at(101_000)
            waitLit(20)
            waitPlacedAThirdDown(20)
            screenshot("lyrics-1400")
            at(106_000)
            waitLit(21)
            waitPlacedAThirdDown(21)
        }

    @Test
    fun aClickOnALineJumpsThere() =
        window {
            waitFor("lyrics-line-4")
            onNodeWithTag("lyrics-line-4").performClick()
            waitUntil("sought", 10_000) { engine.seeks.lastOrNull() == 21_000L }
            waitLit(4)
            assertEquals(21_000L, player.positionMs.value)
        }

    @Test
    fun scrollingByHandStopsTheFollowingForAWhile() =
        window {
            waitFor("lyrics-line-0")
            at(101_000)
            waitPlacedAThirdDown(20)

            wheel(3f)
            waitFor("lyrics-follow")
            waitForIdle()
            val scrolled = place(20)
            assertTrue("the wheel moved the list ($scrolled)", scrolled < 0.25f || scrolled > 0.42f)
            at(111_000)
            waitLit(22)
            assertEquals("the list stays put", scrolled, place(20), 0.01f)
            screenshot("lyrics-scrolled")

            mainClock.advanceTimeBy(FollowAgainAfterMs + 500)
            waitGone("lyrics-follow")
            waitPlacedAThirdDown(22)
        }

    @Test
    fun theFollowButtonFollowsAtOnce() =
        window {
            waitFor("lyrics-line-0")
            at(101_000)
            waitPlacedAThirdDown(20)
            wheel(8f)
            waitFor("lyrics-follow")
            onNodeWithTag("lyrics-follow").performClick()
            waitGone("lyrics-follow")
            waitPlacedAThirdDown(20)
        }

    @Test
    fun wordsWithoutTimesCanOnlyBeRead() {
        answer = "A first line\nA second line"
        window {
            waitFor("lyrics-line-1")
            onNodeWithTag("lyrics-line-0").assertHasNoClickAction()
            at(30_000)
            onAllNodes(isSelected() and hasAnyAncestor(hasTestTag("lyrics-list"))).assertCountEquals(0)
        }
    }

    @Test
    fun whenNothingIsFoundTheSearchCanBeRepeated() {
        answer = LYRICS_NOT_FOUND
        window {
            waitFor("lyrics-none")
            answer = timed
            onNodeWithTag("lyrics-retry").performClick()
            waitFor("lyrics-line-0")
            assertEquals(listOf(false, true), askedAgain.toList())
        }
    }

    @Test
    fun theNextSongsLyricsAreThereAtOnce() =
        window {
            waitFor("lyrics-line-0")
            val preloader = LyricsPreloader(player, saved.settings, lyrics, settleMillis = 0)
            preloader.use {
                answer = "[00:01.00]Words of the second song"
                val second = Track(id = "second", title = "Another Song", artists = "The Examples", durationSeconds = 100)
                player.queue.add(listOf(second))
                waitUntil("fetched ahead", 10_000) { askedAgain.size == 2 }
                waitUntil("saved", 10_000) { runBlocking { saved.database.getLyricsById("second") != null } }

                player.next()
                waitForIdle()
                onNodeWithTag("lyrics-loading").assertDoesNotExist()
                onNodeWithTag("lyrics-line-0").assertTextEquals("Words of the second song")
                assertEquals("nothing more was asked", 2, askedAgain.size)
            }
        }

    @Test
    fun aJapaneseSongShowsRomajiUnderEachLine() {
        val japanese = listOf("君の名前を呼んだ", "夜空に星が光る", "忘れないで", "また会いましょう")
        answer = japanese.mapIndexed { index, text -> "[00:0${index + 1}.00]$text" }.joinToString("\n")
        window {
            waitUntil("romaji", 20_000) { latinLines(3) == 1 }
            japanese.indices.forEach { index ->
                val shown =
                    onNodeWithTag("lyrics-line-$index").fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
                assertEquals(japanese[index], shown[0])
                assertTrue("romaji under line $index: $shown", shown.size == 2 && shown[1].all { it.code < 0x250 })
                println("${shown[0]} -> ${shown[1]}")
            }
            at(2_000)
            waitLit(1)
            screenshot("lyrics-japanese")

            runBlocking { saved.settings.set(LyricsRomanizeJapaneseKey, false) }
            waitUntil("no romaji", 10_000) { latinLines(0) == 0 }
        }
    }

    @Test
    fun aSongInAnotherLanguageShowsTranslatedLines() {
        val spanish = listOf("El gato duerme en la casa", "Mañana vamos a la playa")
        answer = "[00:01.00]${spanish[0]}\n[00:04.00]${spanish[1]}"
        runBlocking { saved.settings.set(TranslatorTargetLangKey, "GERMAN") }
        window {
            waitFor("lyrics-line-1")
            assertTrue("nothing is sent before it is switched on", askedToTranslate.isEmpty())
            onNodeWithTag("lyrics-translate").performClick()
            waitUntil("translated", 10_000) { translatedLines(1) == 1 }
            onNodeWithTag("lyrics-line-1").assertTextContains("In de: ${spanish[1]}")
            at(1_000)
            waitLit(0)
            screenshot("lyrics-translated")
            assertEquals(listOf("de"), askedToTranslate.toList())

            onNodeWithTag("lyrics-translate").performClick()
            waitUntil("switched off", 10_000) { translatedLines(0) == 0 }

            translatorBroken = true
            onNodeWithTag("lyrics-translate").performClick()
            waitFor("lyrics-translation-failed")
            assertEquals(0, translatedLines(0))
        }
    }

    @Test
    fun ctrlLOpensAndClosesTheLyricsAlsoInASmallWindow() =
        window(width = 900, height = 600) {
            waitFor("lyrics-line-0")
            at(51_000)
            waitLit(10)
            waitPlacedAThirdDown(10)
            screenshot("lyrics-900")
            ctrlL()
            waitGone("full-player")
        }
}

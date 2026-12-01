/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.testTracks
import app.yumadesktop.player.waitFor
import app.yumadesktop.search.FakeSearchSource
import app.yumadesktop.search.SearchController
import app.yumadesktop.search.SearchHistory
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.theme.ThemeSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Done check of task 2.7: every row of the shortcut table (plan section 8). */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class ShortcutTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val navigator = Navigator()
    private val shell = ShellState()

    @After
    fun tearDown() = player.close()

    private fun press(
        key: Key,
        ctrl: Boolean = false,
        alt: Boolean = false,
        type: KeyEventType = KeyEventType.KeyDown,
    ) = handleShortcut(
        KeyEvent(key = key, type = type, isCtrlPressed = ctrl, isAltPressed = alt),
        navigator,
        onQueue = shell::toggleQueue,
        player = player,
        shell = shell,
    )

    private fun tap(
        key: Key,
        ctrl: Boolean = false,
    ): Boolean {
        val used = press(key, ctrl)
        press(key, ctrl, type = KeyEventType.KeyUp)
        return used
    }

    private val song get() = player.queue.state.value.current?.track?.id

    private fun start() {
        player.play(testTracks("abc"), 1)
        waitFor("playing") { player.state.value.status == PlaybackStatus.PLAYING }
    }

    @Test
    fun spaceTogglesOnceEvenWhenHeld() {
        start()
        assertTrue(press(Key.Spacebar))
        press(Key.Spacebar) // auto-repeat
        press(Key.Spacebar)
        waitFor("paused") { player.state.value.status == PlaybackStatus.PAUSED }
        assertFalse(player.state.value.showsPause)
        assertTrue("release swallowed", press(Key.Spacebar, type = KeyEventType.KeyUp))
        tap(Key.Spacebar)
        waitFor("playing") { player.state.value.status == PlaybackStatus.PLAYING }
    }

    @Test
    fun arrowsSeekAndChangeVolume() {
        start()
        player.seekTo(60_000)
        assertTrue(tap(Key.DirectionRight))
        assertEquals(65_000L, engine.seeks.last())
        tap(Key.DirectionLeft)
        assertEquals(60_000L, engine.seeks.last())
        player.seekTo(2_000)
        tap(Key.DirectionLeft)
        assertEquals("not before the start", 0L, engine.seeks.last())

        player.setVolume(0.5f)
        tap(Key.DirectionUp)
        assertEquals(0.55f, player.volume.value)
        tap(Key.DirectionDown)
        tap(Key.DirectionDown)
        assertEquals(0.45f, player.volume.value)
        repeat(30) { tap(Key.DirectionUp) }
        assertEquals(1f, player.volume.value)
        repeat(30) { tap(Key.DirectionDown) }
        assertEquals(0f, player.volume.value)
    }

    @Test
    fun ctrlArrowsChangeTheSong() {
        start()
        assertTrue(tap(Key.DirectionRight, ctrl = true))
        waitFor("c") { engine.loads.lastOrNull()?.id == "c" }
        waitFor("playing") { player.state.value.status == PlaybackStatus.PLAYING }
        tap(Key.DirectionLeft, ctrl = true)
        waitFor("b") { engine.loads.lastOrNull()?.id == "b" }
    }

    @Test
    fun ctrlFLQ() {
        assertTrue(tap(Key.F, ctrl = true))
        assertEquals(Screen.Search, navigator.current)
        assertTrue(tap(Key.L, ctrl = true))
        assertTrue("Ctrl+L opens the full player", shell.playerOpen)
        assertEquals(PlayerPane.LYRICS, shell.playerPane)
        tap(Key.L, ctrl = true)
        assertFalse("Ctrl+L again closes it", shell.playerOpen)
        assertEquals(Screen.Search, navigator.current)
        tap(Key.Q, ctrl = true)
        assertTrue(shell.queueOpen)
        tap(Key.Q, ctrl = true)
        assertFalse(shell.queueOpen)
        // Alt+Left still goes back.
        assertTrue(press(Key.DirectionLeft, alt = true))
        assertEquals(Screen.Home, navigator.current)
    }

    @Test
    fun escapeAndBackCloseTheFullPlayerFirst() {
        fun escape(type: KeyEventType = KeyEventType.KeyDown) = handleEscape(KeyEvent(key = Key.Escape, type = type), shell)

        navigator.navigate(Screen.Library)
        assertFalse("nothing to close", escape())
        shell.openPlayer()
        assertFalse(escape(KeyEventType.KeyUp))
        assertTrue(escape())
        assertFalse(shell.playerOpen)

        shell.openPlayer()
        assertTrue(press(Key.DirectionLeft, alt = true))
        assertFalse(shell.playerOpen)
        assertEquals("the page under it stays", Screen.Library, navigator.current)

        shell.openPlayer()
        tap(Key.F, ctrl = true)
        assertFalse("search shows", shell.playerOpen)
    }

    @Test
    fun plainKeysAreLeftToTextBoxes() {
        start()
        player.setVolume(0.5f)
        shell.textFieldFocused = true
        assertFalse(tap(Key.Spacebar))
        assertFalse(tap(Key.DirectionLeft))
        assertFalse(tap(Key.DirectionRight))
        assertFalse(tap(Key.DirectionUp))
        assertFalse(tap(Key.DirectionDown))
        assertFalse(tap(Key.DirectionLeft, ctrl = true))
        assertFalse(tap(Key.DirectionRight, ctrl = true))
        assertTrue(player.state.value.showsPause)
        assertEquals(0.5f, player.volume.value)
        assertEquals("b", song)
        assertTrue("Ctrl+Q still works", tap(Key.Q, ctrl = true))
    }

    /** The real search box reports its focus, and lets go after a search or a click elsewhere. */
    @Test
    fun theSearchBoxReportsFocusAndLetsGo() {
        val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
        val search = SearchController(FakeSearchSource(), SearchHistory(settings), suggestionDelayMillis = 0)
        try {
            runDesktopComposeUiTest(width = 1100, height = 700) {
                navigator.navigate(Screen.Search)
                setContent { AppContent(ThemeSettings(), navigator, search, player, shell) }
                onNodeWithTag("search-box").assertIsFocused()
                waitUntil("typing", 10_000) { shell.textFieldFocused }
                onNodeWithTag("search-box").performKeyInput { pressKey(Key.Escape) } // empty box: leave it
                waitUntil("left", 10_000) { !shell.textFieldFocused }

                onNodeWithTag("search-box").performClick()
                waitUntil("typing again", 10_000) { shell.textFieldFocused }
                runOnIdle { navigator.navigate(Screen.Library) } // the box goes away
                waitUntil("gone", 10_000) { !shell.textFieldFocused }
            }
        } finally {
            search.close()
            runBlocking { settings.close() }
        }
    }
}

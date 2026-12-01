/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.notice.Notices
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.SleepTimer
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.arrow_back
import app.yumadesktop.resources.back_button_desc
import app.yumadesktop.resources.desktop_home_empty
import app.yumadesktop.resources.filter_library
import app.yumadesktop.resources.desktop_library_empty
import app.yumadesktop.resources.desktop_lyrics_empty
import app.yumadesktop.resources.desktop_playlist_empty
import app.yumadesktop.resources.history
import app.yumadesktop.resources.home
import app.yumadesktop.resources.lyrics
import app.yumadesktop.resources.search
import app.yumadesktop.resources.settings
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.queue.QueuePanel
import app.yumadesktop.ui.theme.LocalYumaColors
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The sidebar shows only icons when the window is narrower than this. */
val SidebarCollapseBelow = 1000.dp

/** What is open around the pages, and what the keyboard shortcuts need to know. */
@Stable
class ShellState {
    var queueOpen by mutableStateOf(false)

    /** While someone is typing, the plain keys belong to the text box. */
    var textFieldFocused by mutableStateOf(false)

    /** Space is held down: its auto-repeat must not toggle again. */
    internal var spaceHeld = false

    fun toggleQueue() {
        queueOpen = !queueOpen
    }
}

/** Set by [AppShell], so that text boxes can report their focus. */
val LocalShellState = staticCompositionLocalOf<ShellState?> { null }

/** Put on every text box: while it has the focus, Space and the arrows type instead of controlling the player. */
@Composable
fun Modifier.reportsTextFocus(): Modifier {
    val shell = LocalShellState.current ?: return this
    DisposableEffect(shell) { onDispose { shell.textFieldFocused = false } }
    return onFocusChanged { shell.textFieldFocused = it.isFocused }
}

const val SeekStepMs = 5_000L
const val VolumeStep = 0.05f

/**
 * Window-wide keyboard shortcuts (plan section 8). Returns true when the key was used.
 * [onSearch] runs after Ctrl+F has opened the search page; [onQueue] opens or closes the queue.
 * Space and the arrows are left alone while [ShellState.textFieldFocused]; Ctrl+F, Ctrl+L and
 * Ctrl+Q mean nothing in a text box, so they always work.
 */
fun handleShortcut(
    event: KeyEvent,
    navigator: Navigator,
    onSearch: () -> Unit = {},
    onQueue: () -> Unit = {},
    player: PlayerController? = null,
    shell: ShellState? = null,
): Boolean {
    val typing = shell?.textFieldFocused == true
    val ctrlOnly = event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed && !event.isMetaPressed
    val plain = !event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed && !event.isMetaPressed

    if (event.key == Key.Spacebar) {
        if (event.type == KeyEventType.KeyUp) {
            // Swallow the release too, or a focused button would also be "clicked" by it.
            val used = shell?.spaceHeld == true
            shell?.spaceHeld = false
            return used
        }
        if (event.type != KeyEventType.KeyDown || !plain || typing || player == null) return false
        if (shell?.spaceHeld != true) player.togglePlayPause()
        shell?.spaceHeld = true
        return true
    }
    if (event.type != KeyEventType.KeyDown) return false

    return when {
        event.isAltPressed && event.key == Key.DirectionLeft -> navigator.back()
        ctrlOnly && event.key == Key.F -> {
            navigator.navigate(Screen.Search)
            onSearch()
            true
        }
        ctrlOnly && event.key == Key.Q -> {
            onQueue()
            true
        }
        ctrlOnly && event.key == Key.L -> {
            if (navigator.current == Screen.Lyrics) navigator.back() else navigator.navigate(Screen.Lyrics)
            true
        }
        player == null || typing -> false
        ctrlOnly && event.key == Key.DirectionLeft -> {
            player.previous()
            true
        }
        ctrlOnly && event.key == Key.DirectionRight -> {
            player.next()
            true
        }
        plain && event.key == Key.DirectionLeft -> {
            player.seekBy(-SeekStepMs)
            true
        }
        plain && event.key == Key.DirectionRight -> {
            player.seekBy(SeekStepMs)
            true
        }
        plain && event.key == Key.DirectionUp -> {
            player.changeVolume(VolumeStep)
            true
        }
        plain && event.key == Key.DirectionDown -> {
            player.changeVolume(-VolumeStep)
            true
        }
        else -> false
    }
}

/**
 * The window layout: sidebar on the left, the current page next to it, now-playing bar below.
 * [screenContent] draws the body of a page.
 */
@Composable
fun AppShell(
    navigator: Navigator,
    modifier: Modifier = Modifier,
    pinned: List<Screen.Playlist> = emptyList(),
    player: PlayerController? = null,
    shell: ShellState = remember { ShellState() },
    notices: Notices? = null,
    sleepTimer: SleepTimer? = null,
    screenContent: @Composable (Screen) -> Unit = { PlaceholderScreen(it) },
) {
    val focusManager = LocalFocusManager.current
    CompositionLocalProvider(LocalShellState provides shell) {
        // A click on empty space leaves the text box, so the keys control the player again.
        Surface(modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { focusManager.clearFocus() } }) {
        BoxWithConstraints {
            val collapsed = maxWidth < SidebarCollapseBelow
            Column {
                Row(Modifier.weight(1f)) {
                    Sidebar(
                        collapsed = collapsed,
                        current = navigator.current,
                        pinned = pinned,
                        onSelect = navigator::navigate,
                    )
                    Box(Modifier.weight(1f)) {
                        ContentArea(navigator, Modifier, screenContent)
                        if (notices != null) NoticePopup(notices, Modifier.align(Alignment.BottomCenter))
                    }
                    if (shell.queueOpen && player != null) QueuePanel(player, onClose = { shell.queueOpen = false })
                }
                NowPlayingBar(
                    player,
                    queueOpen = shell.queueOpen,
                    onToggleQueue = shell::toggleQueue,
                    sleepTimer = sleepTimer,
                )
            }
        }
        }
    }
}

@Composable
private fun ContentArea(
    navigator: Navigator,
    modifier: Modifier,
    screenContent: @Composable (Screen) -> Unit,
) {
    // Keeps scroll positions and typed text of pages that are still in the back stack.
    val stateHolder = rememberSaveableStateHolder()
    DisposableEffect(navigator, stateHolder) {
        navigator.onRemoved = { stateHolder.removeState(it) }
        onDispose { navigator.onRemoved = {} }
    }

    val screen = navigator.current
    Column(modifier.fillMaxSize()) {
        Row(Modifier.height(64.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (navigator.canGoBack) {
                IconButton(onClick = { navigator.back() }, modifier = Modifier.testTag("nav-back")) {
                    Icon(painterResource(Res.drawable.arrow_back), contentDescription = stringResource(Res.string.back_button_desc))
                }
                Spacer(Modifier.width(4.dp))
            }
            Text(
                screenTitle(screen),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(start = 8.dp).testTag("screen-title"),
                maxLines = 1,
            )
        }
        Box(Modifier.fillMaxSize().testTag("screen-${screen.key}")) {
            stateHolder.SaveableStateProvider(screen.key) { screenContent(screen) }
        }
    }
}

@Composable
private fun screenTitle(screen: Screen): String =
    when (screen) {
        Screen.Home -> stringResource(Res.string.home)
        Screen.Search -> stringResource(Res.string.search)
        Screen.Library -> stringResource(Res.string.filter_library)
        Screen.History -> stringResource(Res.string.history)
        Screen.Lyrics -> stringResource(Res.string.lyrics)
        Screen.Settings -> stringResource(Res.string.settings)
        is Screen.LibraryAlbum -> screen.title
        is Screen.LibraryArtist -> screen.name
        is Screen.Playlist -> playlistTitle(screen)
        is Screen.Album -> screen.title
        is Screen.Artist -> screen.name
        is Screen.ArtistItems -> screen.title
        is Screen.OnlinePlaylist -> screen.title
        is Screen.SpotifyPlaylist -> screen.title
        is Screen.Browse -> screen.title
    }

/** The playlist's name as saved now, so a rename shows at once. */
@Composable
private fun playlistTitle(screen: Screen.Playlist): String {
    val library = LocalLibrary.current ?: return screen.title
    val playlist by remember(library, screen.id) { library.playlists.playlist(screen.id) }.collectAsState(null)
    return playlist?.playlist?.name ?: screen.title
}

/** Stand-in for pages that later tasks build. */
@Composable
fun PlaceholderScreen(screen: Screen) {
    val message =
        when (screen) {
            Screen.Home -> stringResource(Res.string.desktop_home_empty)
            Screen.Search, Screen.Settings, Screen.History -> ""
            is Screen.LibraryAlbum, is Screen.LibraryArtist -> ""
            Screen.Library -> stringResource(Res.string.desktop_library_empty)
            Screen.Lyrics -> stringResource(Res.string.desktop_lyrics_empty)
            is Screen.Playlist -> stringResource(Res.string.desktop_playlist_empty)
            is Screen.Album, is Screen.Artist, is Screen.ArtistItems, is Screen.OnlinePlaylist, is Screen.SpotifyPlaylist, is Screen.Browse -> ""
        }
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message, style = MaterialTheme.typography.bodyLarge, color = LocalYumaColors.current.textSecondary)
    }
}

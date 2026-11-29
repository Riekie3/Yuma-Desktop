/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.player.PlayerController
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.arrow_back
import app.yumadesktop.resources.desktop_back
import app.yumadesktop.resources.desktop_home_empty
import app.yumadesktop.resources.desktop_library
import app.yumadesktop.resources.desktop_library_empty
import app.yumadesktop.resources.desktop_playlist_empty
import app.yumadesktop.resources.home
import app.yumadesktop.resources.search
import app.yumadesktop.ui.queue.QueuePanel
import app.yumadesktop.ui.theme.LocalYumaColors
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The sidebar shows only icons when the window is narrower than this. */
val SidebarCollapseBelow = 1000.dp

/** What is open around the pages. */
@Stable
class ShellState {
    var queueOpen by mutableStateOf(false)

    fun toggleQueue() {
        queueOpen = !queueOpen
    }
}

/**
 * Window-wide keyboard shortcuts. Returns true when the key was used.
 * [onSearch] runs after Ctrl+F has opened the search page; [onQueue] opens or closes the queue (Ctrl+Q).
 */
fun handleShortcut(
    event: KeyEvent,
    navigator: Navigator,
    onSearch: () -> Unit = {},
    onQueue: () -> Unit = {},
): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    return when {
        event.isAltPressed && event.key == Key.DirectionLeft -> navigator.back()
        event.isCtrlPressed && !event.isAltPressed && event.key == Key.F -> {
            navigator.navigate(Screen.Search)
            onSearch()
            true
        }
        event.isCtrlPressed && !event.isAltPressed && event.key == Key.Q -> {
            onQueue()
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
    screenContent: @Composable (Screen) -> Unit = { PlaceholderScreen(it) },
) {
    Surface(modifier.fillMaxSize()) {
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
                    ContentArea(navigator, Modifier.weight(1f), screenContent)
                    if (shell.queueOpen && player != null) QueuePanel(player, onClose = { shell.queueOpen = false })
                }
                NowPlayingBar(player, queueOpen = shell.queueOpen, onToggleQueue = shell::toggleQueue)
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
                    Icon(painterResource(Res.drawable.arrow_back), contentDescription = stringResource(Res.string.desktop_back))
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
        Screen.Library -> stringResource(Res.string.desktop_library)
        is Screen.Playlist -> screen.title
    }

/** Stand-in for pages that later tasks build. */
@Composable
fun PlaceholderScreen(screen: Screen) {
    val message =
        when (screen) {
            Screen.Home -> stringResource(Res.string.desktop_home_empty)
            Screen.Search -> ""
            Screen.Library -> stringResource(Res.string.desktop_library_empty)
            is Screen.Playlist -> stringResource(Res.string.desktop_playlist_empty)
        }
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message, style = MaterialTheme.typography.bodyLarge, color = LocalYumaColors.current.textSecondary)
    }
}

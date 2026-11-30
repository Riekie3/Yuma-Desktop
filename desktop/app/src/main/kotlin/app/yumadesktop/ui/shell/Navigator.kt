/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf

/** A page shown in the content area. */
sealed interface Screen {
    /** Stable id, used to keep each page's scroll position and for UI tests. */
    val key: String

    data object Home : Screen {
        override val key = "home"
    }

    data object Search : Screen {
        override val key = "search"
    }

    data object Library : Screen {
        override val key = "library"
    }

    data object History : Screen {
        override val key = "history"
    }

    /** Opened with Ctrl+L; the words come in Phase 6. */
    data object Lyrics : Screen {
        override val key = "lyrics"
    }

    data object Settings : Screen {
        override val key = "settings"
    }

    /** The library's songs of one album. */
    data class LibraryAlbum(
        val id: String,
        val title: String,
    ) : Screen {
        override val key = "library-album-$id"
    }

    /** The library's songs of one artist. */
    data class LibraryArtist(
        val id: String,
        val name: String,
    ) : Screen {
        override val key = "library-artist-$id"
    }

    data class Playlist(
        val id: String,
        val title: String,
    ) : Screen {
        override val key = "playlist-$id"
    }
}

/** Simple back stack. The last entry is the page on screen; the first can never be popped. */
@Stable
class Navigator(
    start: Screen = Screen.Home,
    private val maxDepth: Int = 50,
) {
    private val stack = mutableStateListOf(start)

    val current: Screen get() = stack.last()

    val canGoBack: Boolean get() = stack.size > 1

    /** Called with the key of every page that leaves the stack, so its saved state can be dropped. */
    var onRemoved: (String) -> Unit = {}

    /** Opens [screen]. Opening the page already on screen does nothing. */
    fun navigate(screen: Screen) {
        if (screen == current) return
        stack.add(screen)
        if (stack.size > maxDepth) removed(stack.removeAt(0))
    }

    /** Returns false when there is nothing to go back to. */
    fun back(): Boolean {
        if (!canGoBack) return false
        removed(stack.removeAt(stack.lastIndex))
        return true
    }

    private fun removed(screen: Screen) {
        if (screen !in stack) onRemoved(screen.key)
    }
}

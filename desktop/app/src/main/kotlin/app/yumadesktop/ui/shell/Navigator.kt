/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import app.yumadesktop.library.AutoPlaylistKind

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

    data object Settings : Screen {
        override val key = "settings"
    }

    /** Moods and genres, with the ways to new releases and charts. */
    data object Explore : Screen {
        override val key = "explore"
    }

    data object NewReleases : Screen {
        override val key = "new-releases"
    }

    data object Charts : Screen {
        override val key = "charts"
    }

    /** Statistics of the local listening history. */
    data object Stats : Screen {
        override val key = "stats"
    }

    data object YearInMusic : Screen {
        override val key = "year-in-music"
    }

    /** The announcements of the app's makers. */
    data object News : Screen {
        override val key = "news"
    }

    data class NewsArticle(
        val id: String,
        val title: String,
    ) : Screen {
        override val key = "news-article-$id"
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

    /** Every liked song, or the most played ones. */
    data class AutoPlaylist(
        val kind: AutoPlaylistKind,
    ) : Screen {
        override val key = "auto-playlist-${kind.name.lowercase()}"
    }

    data class Playlist(
        val id: String,
        val title: String,
    ) : Screen {
        override val key = "playlist-$id"
    }

    /** An album on YouTube Music; [title] shows until the page has loaded. */
    data class Album(
        val browseId: String,
        val title: String,
    ) : Screen {
        override val key = "album-$browseId"
    }

    /** An artist on YouTube Music. */
    data class Artist(
        val browseId: String,
        val name: String,
    ) : Screen {
        override val key = "artist-$browseId"
    }

    /** Everything behind a row of an artist's page ("see all"). */
    data class ArtistItems(
        val browseId: String,
        val params: String?,
        val title: String,
    ) : Screen {
        override val key = "artist-items-$browseId-${params.orEmpty()}"
    }

    /** A playlist on YouTube Music (not one saved here: that is [Playlist]). */
    data class OnlinePlaylist(
        val playlistId: String,
        val title: String,
    ) : Screen {
        override val key = "online-playlist-$playlistId"
    }

    /** A playlist of the signed-in Spotify account. */
    data class SpotifyPlaylist(
        val playlistId: String,
        val title: String,
    ) : Screen {
        override val key = "spotify-playlist-$playlistId"
    }

    /** Any other YouTube Music page of rows: "more" of a section, a mood or a genre. */
    data class Browse(
        val browseId: String,
        val params: String?,
        val title: String,
    ) : Screen {
        override val key = "browse-$browseId-${params.orEmpty()}"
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

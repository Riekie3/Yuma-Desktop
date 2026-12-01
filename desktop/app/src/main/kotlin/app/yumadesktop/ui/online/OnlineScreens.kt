/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.online

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import app.yumadesktop.player.Track
import app.yumadesktop.ui.items.LocalPageActions
import app.yumadesktop.ui.items.PageActions
import app.yumadesktop.ui.shell.PlaceholderScreen
import app.yumadesktop.ui.shell.Screen

/** The pages read from YouTube Music. */
val Screen.isOnline: Boolean
    get() =
        when (this) {
            is Screen.Album, is Screen.Artist, is Screen.ArtistItems, is Screen.OnlinePlaylist, is Screen.SpotifyPlaylist -> true
            is Screen.Browse, Screen.Explore, Screen.NewReleases, Screen.Charts -> true
            else -> false
        }

@Composable
fun OnlineScreens(
    screen: Screen,
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
    onOpen: (Screen) -> Unit,
) {
    val actions = remember(nowPlayingId, onPlay, onOpen) { PageActions(nowPlayingId, onPlay, onOpen) }
    CompositionLocalProvider(LocalPageActions provides actions) {
        when (screen) {
            is Screen.Album -> AlbumScreen(screen.browseId)
            is Screen.Artist -> ArtistScreen(screen.browseId)
            is Screen.ArtistItems -> ArtistItemsScreen(screen)
            is Screen.OnlinePlaylist -> OnlinePlaylistScreen(screen.playlistId)
            is Screen.SpotifyPlaylist -> SpotifyPlaylistScreen(screen.playlistId, screen.title)
            is Screen.Browse -> BrowseScreen(screen)
            Screen.Explore -> ExploreScreen()
            Screen.NewReleases -> NewReleasesScreen()
            Screen.Charts -> ChartsScreen()
            else -> PlaceholderScreen(screen)
        }
    }
}

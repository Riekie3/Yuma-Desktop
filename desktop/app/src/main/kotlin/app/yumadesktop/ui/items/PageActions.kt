/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.items

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import app.yumadesktop.player.Track
import app.yumadesktop.player.toTrack
import app.yumadesktop.ui.shell.Screen
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem

/** What items on a page can do: open another page, or play songs. */
@Immutable
class PageActions(
    /** The song in the player, to light it up. */
    val nowPlayingId: String? = null,
    val play: ((List<Track>, Int) -> Unit)? = null,
    val open: (Screen) -> Unit = {},
)

val LocalPageActions = compositionLocalOf { PageActions() }

/** The page an item opens, or null for a song (which plays instead). */
fun YTItem.screen(): Screen? =
    when (this) {
        is SongItem -> null
        is AlbumItem -> Screen.Album(browseId, title)
        is ArtistItem -> Screen.Artist(id, title)
        is PlaylistItem -> Screen.OnlinePlaylist(id, title)
    }

/** The page behind a "more" link of a row, named [title]. */
fun BrowseEndpoint.screen(title: String): Screen =
    when {
        browseId.startsWith("MPRE") -> Screen.Album(browseId, title)
        isArtistEndpoint || browseId.startsWith("UC") && params == null -> Screen.Artist(browseId, title)
        browseId.startsWith("VL") -> Screen.OnlinePlaylist(browseId.removePrefix("VL"), title)
        else -> Screen.Browse(browseId, params, title)
    }

/**
 * Plays [item] when it is a song, together with the other songs of [siblings] after and before
 * it; otherwise opens its page.
 */
fun PageActions.activate(
    item: YTItem,
    siblings: List<YTItem> = listOf(item),
) {
    if (item is SongItem) {
        val songs = siblings.filterIsInstance<SongItem>().ifEmpty { listOf(item) }
        val index = songs.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
        play?.invoke(songs.map { it.toTrack() }, index)
    } else {
        item.screen()?.let(open)
    }
}

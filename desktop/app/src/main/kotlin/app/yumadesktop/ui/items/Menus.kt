/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.items

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import app.yumadesktop.data.db.entities.Album
import app.yumadesktop.data.db.entities.Artist
import app.yumadesktop.data.db.entities.LibraryAlbum
import app.yumadesktop.data.db.entities.LocalItem
import app.yumadesktop.data.db.entities.Playlist
import app.yumadesktop.data.db.entities.Song
import app.yumadesktop.library.SpeedDialPin
import app.yumadesktop.library.SpeedDialPinType
import app.yumadesktop.library.toTrack
import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.platform.Log
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.player.TrackArtist
import app.yumadesktop.player.toTrack
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.action_like
import app.yumadesktop.resources.add_to_library
import app.yumadesktop.resources.add_to_playlist
import app.yumadesktop.resources.add_to_queue
import app.yumadesktop.resources.copy_link
import app.yumadesktop.resources.desktop_download_all
import app.yumadesktop.resources.desktop_remove_downloads
import app.yumadesktop.resources.desktop_block_named
import app.yumadesktop.resources.desktop_unsubscribe
import app.yumadesktop.resources.desktop_view_named
import app.yumadesktop.resources.play_next
import app.yumadesktop.resources.remove_from_library
import app.yumadesktop.resources.subscribe
import app.yumadesktop.resources.view_album
import app.yumadesktop.resources.view_artist
import app.yumadesktop.spotify.SpotifySong
import app.yumadesktop.ui.library.LocalDownloads
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.library.LocalLibraryDialogs
import app.yumadesktop.ui.library.MenuAction
import app.yumadesktop.ui.library.SongMenu
import app.yumadesktop.ui.library.YumaMenu
import app.yumadesktop.ui.library.pinLabel
import app.yumadesktop.ui.online.wholePlaylist
import app.yumadesktop.ui.shell.Screen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import org.jetbrains.compose.resources.stringResource

/** A long list of artists does not fill a menu. */
private const val MAX_NAMED_ARTISTS = 3

private const val MUSIC = "https://music.youtube.com"

/** What right-click menus need besides the library: the player, other pages and a place to work. */
@Immutable
class MenuHost(
    val player: PlayerController? = null,
    val notices: Notices? = null,
    private val scope: CoroutineScope? = null,
    val open: ((Screen) -> Unit)? = null,
) {
    /** Reads something (which may take a moment), then does [use] with it. A failure is said. */
    fun <T> read(
        fetch: suspend () -> T,
        use: suspend (T) -> Unit,
    ) {
        scope?.launch {
            try {
                use(fetch())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("menu", "Could not read the songs: ${e.javaClass.simpleName}")
                notices?.show(Notice.SongsNotRead)
            }
        }
    }

    /** [read] for songs: a list with nothing in it counts as a failure. */
    fun withSongs(
        songs: suspend () -> List<Track>,
        use: (List<Track>) -> Unit,
    ) = read(songs) { if (it.isEmpty()) notices?.show(Notice.SongsNotRead) else use(it) }
}

val LocalMenuHost = staticCompositionLocalOf { MenuHost() }

/** "Play next" and "Add to queue"; nothing without a player. */
@Composable
fun queueChoices(songs: (suspend () -> List<Track>)?): List<MenuAction> {
    val host = LocalMenuHost.current
    val player = host.player
    if (player == null || songs == null) return emptyList()
    val next = stringResource(Res.string.play_next)
    val add = stringResource(Res.string.add_to_queue)
    return listOf(
        MenuAction(next) {
            host.withSongs(songs) {
                player.playNext(it)
                host.notices?.show(Notice.PlayingNext)
            }
        },
        MenuAction(add) {
            host.withSongs(songs) {
                player.addToQueue(it)
                host.notices?.show(Notice.AddedToQueue)
            }
        },
    )
}

/** "Add to playlist": opens the list of playlists for these songs. */
@Composable
fun playlistChoice(songs: suspend () -> List<Track>): List<MenuAction> {
    val host = LocalMenuHost.current
    val dialogs = LocalLibraryDialogs.current
    if (LocalLibrary.current == null || dialogs == null) return emptyList()
    val label = stringResource(Res.string.add_to_playlist)
    return listOf(MenuAction(label) { host.withSongs(songs) { dialogs.addToPlaylist = it } })
}

/** "View artist" (or "View <name>" when there are several) and "View album". */
@Composable
fun pageChoices(
    artists: List<TrackArtist>,
    album: Screen? = null,
): List<MenuAction> {
    val open = LocalMenuHost.current.open ?: return emptyList()
    val pages = artists.mapNotNull { artist -> artist.screen()?.let { artist.name to it } }.take(MAX_NAMED_ARTISTS)
    val choices =
        pages.map { (name, page) ->
            val label =
                if (pages.size == 1) {
                    stringResource(Res.string.view_artist)
                } else {
                    stringResource(Res.string.desktop_view_named, name)
                }
            MenuAction(label) { open(page) }
        }
    if (album == null) return choices
    val albumLabel = stringResource(Res.string.view_album)
    return choices + MenuAction(albumLabel) { open(album) }
}

@Composable
fun linkChoice(link: String?): List<MenuAction> {
    if (link.isNullOrBlank()) return emptyList()
    val copy = rememberCopyLink()
    val label = stringResource(Res.string.copy_link)
    return listOf(MenuAction(label) { copy(link) })
}

/** "Block <artist>". Only an artist with an id can be blocked, as on Android. */
@Composable
fun blockChoices(
    artists: List<TrackArtist>,
    thumbnail: String? = null,
): List<MenuAction> {
    val library = LocalLibrary.current ?: return emptyList()
    return artists
        .filter { !it.id.isNullOrBlank() && it.name.isNotBlank() }
        .take(MAX_NAMED_ARTISTS)
        .map { artist ->
            val label = stringResource(Res.string.desktop_block_named, artist.name)
            MenuAction(label) { library.artistBlocks.block(artist.id!!, artist.name, thumbnail) }
        }
}

/** "Download all" and, for what is saved here, "Remove downloads". */
@Composable
private fun downloadAllChoices(
    songs: suspend () -> List<Track>,
    removable: Boolean,
): List<MenuAction> {
    val downloads = LocalDownloads.current ?: return emptyList()
    val host = LocalMenuHost.current
    val download = stringResource(Res.string.desktop_download_all)
    val remove = stringResource(Res.string.desktop_remove_downloads)
    val adding = MenuAction(download) { host.withSongs(songs) { downloads.download(it) } }
    if (!removable) return listOf(adding)
    return listOf(adding, MenuAction(remove) { host.withSongs(songs) { all -> downloads.remove(all.map { it.id }) } })
}

/**
 * The right-click menu of a row that stands for several songs: an album, an artist or a
 * playlist. [save] is its "like": saving to the library or subscribing.
 */
@Composable
private fun CollectionMenu(
    songs: (suspend () -> List<Track>)?,
    link: String?,
    artists: List<TrackArtist> = emptyList(),
    save: MenuAction? = null,
    pin: SpeedDialPin? = null,
    block: List<TrackArtist> = emptyList(),
    thumbnail: String? = null,
    extra: List<MenuAction> = emptyList(),
    /** An album or playlist: its songs can be kept on this computer. */
    keep: Boolean = false,
    /** Also offer to remove them (for what is saved here). */
    removable: Boolean = false,
    content: @Composable () -> Unit,
) {
    val library = LocalLibrary.current
    val keeping = if (keep && songs != null) downloadAllChoices(songs, removable) else emptyList()
    val actions =
        buildList {
            addAll(queueChoices(songs))
            if (songs != null) addAll(playlistChoice(songs))
            save?.let(::add)
            addAll(keeping)
            addAll(pageChoices(artists))
            addAll(linkChoice(link))
            if (library != null && pin != null) {
                val label = pinLabel(pin)
                add(MenuAction(label) { library.speedDial.toggle(pin) })
            }
            addAll(extra)
            addAll(blockChoices(block, thumbnail))
        }
    if (actions.isEmpty()) content() else YumaMenu({ actions }, content)
}

/** The menu of anything found on YouTube Music. */
@Composable
fun YtItemMenu(
    item: YTItem,
    content: @Composable () -> Unit,
) {
    when (item) {
        is SongItem -> {
            val track = remember(item) { item.toTrack() }
            SongMenu(track, content = content)
        }
        is AlbumItem -> OnlineAlbumMenu(item, content)
        is ArtistItem -> OnlineArtistMenu(item, content)
        is PlaylistItem -> OnlinePlaylistMenu(item, content)
    }
}

/** What the lists leave out is left out of what a menu queues, too. */
@Composable
private fun filtered(songs: suspend () -> List<SongItem>): suspend () -> List<Track> {
    val library = LocalLibrary.current
    return {
        val read = songs()
        (library?.currentFilter()?.apply(read) ?: read).map { it.toTrack() }
    }
}

@Composable
private fun OnlineAlbumMenu(
    item: AlbumItem,
    content: @Composable () -> Unit,
) {
    val library = LocalLibrary.current
    val api = LocalOnline.current?.api
    val host = LocalMenuHost.current
    val songs = api?.let { filtered { it.album(item.browseId).songs } }
    val savedIds = remember(library) { library?.bookmarks?.savedAlbumIds ?: flowOf(emptySet()) }
    val saved by savedIds.collectAsState(emptySet())
    val save =
        if (library == null || api == null) {
            null
        } else {
            val label =
                stringResource(
                    if (item.browseId in saved) Res.string.remove_from_library else Res.string.add_to_library,
                )
            MenuAction(label) { host.read({ api.album(item.browseId) }) { library.bookmarks.toggleAlbum(it) } }
        }
    val artists = item.artists.orEmpty().map { TrackArtist(it.id, it.name) }
    CollectionMenu(
        songs = songs,
        link = item.shareLink,
        artists = artists,
        save = save,
        block = artists,
        keep = true,
        content = content,
    )
}

@Composable
private fun OnlineArtistMenu(
    item: ArtistItem,
    content: @Composable () -> Unit,
) {
    val library = LocalLibrary.current
    val api = LocalOnline.current?.api
    // An artist's songs here are the ones the artist's page lists first.
    val songs =
        api?.let {
            filtered {
                it
                    .artist(item.id)
                    .sections
                    .firstNotNullOfOrNull { section -> section.items.filterIsInstance<SongItem>().ifEmpty { null } }
                    .orEmpty()
            }
        }
    val subscribedIds = remember(library) { library?.bookmarks?.subscribedArtistIds ?: flowOf(emptySet()) }
    val subscribed by subscribedIds.collectAsState(emptySet())
    val save =
        library?.let {
            val label = stringResource(if (item.id in subscribed) Res.string.desktop_unsubscribe else Res.string.subscribe)
            MenuAction(label) { it.bookmarks.toggleArtist(item) }
        }
    val self = listOf(TrackArtist(item.id, item.title))
    CollectionMenu(
        songs = songs,
        link = item.shareLink,
        artists = self,
        save = save,
        block = self,
        thumbnail = item.thumbnail,
        content = content,
    )
}

@Composable
private fun OnlinePlaylistMenu(
    item: PlaylistItem,
    content: @Composable () -> Unit,
) {
    val library = LocalLibrary.current
    val api = LocalOnline.current?.api
    val host = LocalMenuHost.current
    val songs = api?.let { filtered { it.wholePlaylist(item.id).songs } }
    val savedIds = remember(library) { library?.bookmarks?.savedPlaylistIds ?: flowOf(emptySet()) }
    val saved by savedIds.collectAsState(emptySet())
    // The account's own playlists are in the library already.
    val save =
        if (library == null || api == null || item.isEditable) {
            null
        } else {
            val inLibrary = item.id in saved
            val label = stringResource(if (inLibrary) Res.string.remove_from_library else Res.string.add_to_library)
            MenuAction(label) {
                if (inLibrary) {
                    host.read({ library.playlists.savedCopy(item.id).first() }) { copy ->
                        copy?.let { library.playlists.removeSaved(it.playlist) }
                    }
                } else {
                    host.read({ api.wholePlaylist(item.id) }) { library.playlists.saveOnline(it.playlist, it.songs) }
                }
            }
        }
    CollectionMenu(songs = songs, link = item.shareLink, save = save, keep = true, content = content)
}

/** The menu of anything saved on this computer. [extra] adds what only makes sense in that list. */
@Composable
fun LocalItemMenu(
    item: LocalItem,
    extra: List<MenuAction> = emptyList(),
    content: @Composable () -> Unit,
) {
    val library = LocalLibrary.current
    if (library == null) {
        content()
        return
    }
    when (item) {
        is Song -> {
            val track = remember(item) { item.toTrack() }
            SongMenu(track, extra, content = content)
        }
        is Album -> AlbumMenu(item.id, item, item.artists.map { TrackArtist(it.id, it.name) }, extra, content)
        is Artist -> {
            val subscribed = item.artist.bookmarkedAt != null
            val label = stringResource(if (subscribed) Res.string.desktop_unsubscribe else Res.string.subscribe)
            val self = listOf(TrackArtist(item.id, item.artist.name))
            CollectionMenu(
                songs = { library.browse.artistSongs(item.id).first().map { it.toTrack() } },
                // An artist added on this computer has no page to link to.
                link = item.id.takeUnless { it.startsWith("LA") }?.let { "$MUSIC/channel/$it" },
                artists = self,
                save = MenuAction(label) { library.bookmarks.toggleSavedArtist(item.id) },
                pin = SpeedDialPin(SpeedDialPinType.ARTIST, item.id),
                block = self,
                thumbnail = item.artist.thumbnailUrl,
                extra = extra,
                content = content,
            )
        }
        is Playlist ->
            CollectionMenu(
                songs = { library.playlists.songs(item.id).first().map { it.song.toTrack() } },
                link = item.playlist.browseId?.let { "$MUSIC/playlist?list=$it" },
                pin = SpeedDialPin(SpeedDialPinType.PLAYLIST, item.id),
                extra = extra,
                keep = true,
                removable = true,
                content = content,
            )
    }
}

/**
 * The menu of an album in the library's list. The list only knows the album's name, so the rest
 * is read for the rows on screen. An album known only from its songs cannot be saved.
 */
@Composable
fun LibraryAlbumMenu(
    album: LibraryAlbum,
    content: @Composable () -> Unit,
) {
    val library = LocalLibrary.current
    if (library == null) {
        content()
        return
    }
    val saved by remember(library, album.id) { library.database.album(album.id) }.collectAsState(null)
    val songs by remember(library, album.id) { library.browse.albumSongs(album.id) }.collectAsState(emptyList())
    val artists =
        saved?.artists.orEmpty().ifEmpty { songs.firstOrNull()?.artists.orEmpty() }.map { TrackArtist(it.id, it.name) }
    AlbumMenu(album.id, saved, artists, emptyList(), content)
}

/** [saved] is the album's own entry in the database, when it has one. */
@Composable
private fun AlbumMenu(
    id: String,
    saved: Album?,
    artists: List<TrackArtist>,
    extra: List<MenuAction>,
    content: @Composable () -> Unit,
) {
    val library = LocalLibrary.current ?: return content()
    val save =
        saved?.let {
            val label =
                stringResource(
                    if (it.album.bookmarkedAt != null) Res.string.remove_from_library else Res.string.add_to_library,
                )
            MenuAction(label) { library.bookmarks.toggleSavedAlbum(id) }
        }
    CollectionMenu(
        songs = { library.browse.albumSongs(id).first().map { it.toTrack() } },
        link =
            saved?.album?.playlistId?.let { "$MUSIC/playlist?list=$it" }
                ?: id.takeIf { it.startsWith("MPRE") }?.let { "$MUSIC/browse/$it" },
        artists = artists,
        save = save,
        pin = SpeedDialPin(SpeedDialPinType.ALBUM, id),
        block = artists,
        extra = extra,
        keep = true,
        removable = true,
        content = content,
    )
}

/** The menu of a Spotify song: it is looked up on YouTube Music when a choice is made. */
@Composable
fun SpotifySongMenu(
    song: SpotifySong,
    content: @Composable () -> Unit,
) {
    val matcher = LocalOnline.current?.spotifyMatcher
    val library = LocalLibrary.current
    val host = LocalMenuHost.current
    val songs: (suspend () -> List<Track>)? = matcher?.let { { listOfNotNull(it.match(song)) } }
    val likeLabel = stringResource(Res.string.action_like)
    val save =
        if (library == null || songs == null) {
            null
        } else {
            MenuAction(likeLabel) { host.withSongs(songs) { found -> found.forEach(library.likes::like) } }
        }
    CollectionMenu(songs = songs, link = "https://open.spotify.com/track/${song.id}", save = save, content = content)
}

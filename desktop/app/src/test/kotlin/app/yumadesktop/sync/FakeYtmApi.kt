/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.sync

import re.muwmix.yuma.innertube.models.Album
import re.muwmix.yuma.innertube.models.AlbumItem
import re.muwmix.yuma.innertube.models.Artist
import re.muwmix.yuma.innertube.models.ArtistItem
import re.muwmix.yuma.innertube.models.PlaylistItem
import re.muwmix.yuma.innertube.models.SongItem
import re.muwmix.yuma.innertube.pages.AlbumPage
import java.io.IOException

/** A made-up YouTube Music account. Names in [failing] answer with an error. */
class FakeYtmApi :
    YtmApi,
    YtmEdits {
    var liked = listOf<SongItem>()
    var library = listOf<SongItem>()
    var albums = listOf<AlbumItem>()
    var artists = listOf<ArtistItem>()
    var playlists = listOf<PlaylistItem>()

    /** Songs of each playlist, by its browse id. */
    val contents = mutableMapOf<String, List<SongItem>>()
    val albumSongs = mutableMapOf<String, List<SongItem>>()
    val failing = mutableSetOf<String>()

    /** Playlists whose own page offers editing. */
    val editablePages = mutableSetOf<String>()

    /** Everything that was asked for, in order. */
    val asked = mutableListOf<String>()

    /** The changes that arrived, in order. */
    val edits = mutableListOf<String>()

    private fun <T> change(
        kind: String,
        line: String,
        value: T,
    ): Result<T> {
        if (kind in failing) return Result.failure(IOException("$kind is offline"))
        synchronized(edits) { edits += line }
        return Result.success(value)
    }

    override suspend fun like(
        songId: String,
        liked: Boolean,
    ) = change("like", "like $songId $liked", Unit)

    override suspend fun dislike(songId: String) = change("dislike", "dislike $songId", Unit)

    override suspend fun addToPlaylist(
        playlistId: String,
        songId: String,
    ) = change("add", "add $playlistId $songId", "entry-$songId")

    override suspend fun entryIds(
        playlistId: String,
        songId: String,
    ) = Result.success(contents[playlistId].orEmpty().filter { it.id == songId }.mapNotNull { it.setVideoId })

    override suspend fun removeFromPlaylist(
        playlistId: String,
        songId: String,
        entryId: String,
    ) = change("remove", "remove $playlistId $songId $entryId", Unit)

    override suspend fun saveList(
        playlistId: String,
        saved: Boolean,
    ) = change("list", "list $playlistId $saved", Unit)

    override suspend fun renamePlaylist(
        playlistId: String,
        name: String,
    ) = change("rename", "rename $playlistId $name", Unit)

    override suspend fun moveInPlaylist(
        playlistId: String,
        entryId: String,
        beforeEntryId: String?,
    ) = change("move", "move $playlistId $entryId before $beforeEntryId", Unit)

    override suspend fun subscribe(
        artistId: String,
        channelId: String?,
        subscribed: Boolean,
    ) = change("subscribe", "subscribe $artistId $subscribed", Unit)

    private fun <T> answer(
        what: String,
        value: () -> T,
    ): Result<T> {
        synchronized(asked) { asked += what }
        return if (what in failing) Result.failure(IOException("$what is offline")) else Result.success(value())
    }

    override suspend fun playlist(playlistId: String) =
        if (playlistId == "LM") {
            answer("liked") { PlaylistContents(liked) }
        } else {
            answer("playlist:$playlistId") { PlaylistContents(contents[playlistId].orEmpty(), playlistId in editablePages) }
        }

    override suspend fun librarySongs() = answer("library") { library }

    override suspend fun savedAlbums() = answer("albums") { albums }

    override suspend fun subscribedArtists() = answer("artists") { artists }

    override suspend fun savedPlaylists() = answer("playlists") { playlists }

    override suspend fun album(browseId: String) =
        answer("album:$browseId") {
            val item = albums.first { it.browseId == browseId }
            AlbumPage(
                album = item,
                songs = albumSongs[browseId].orEmpty().map { it.copy(album = Album(item.title, browseId)) },
                otherVersions = emptyList(),
            )
        }
}

fun songItem(
    id: String,
    setVideoId: String? = null,
) = SongItem(
    id = id,
    title = "Song $id",
    artists = listOf(Artist("Singer $id", "UC$id")),
    duration = 180,
    thumbnail = "https://example.com/$id.jpg",
    setVideoId = setVideoId,
)

fun albumItem(id: String) =
    AlbumItem(
        browseId = id,
        playlistId = "OLAK$id",
        title = "Album $id",
        artists = listOf(Artist("Band $id", "UCband$id")),
        thumbnail = "https://example.com/$id.jpg",
    )

fun artistItem(id: String) =
    ArtistItem(
        id = id,
        title = "Artist $id",
        thumbnail = null,
        shuffleEndpoint = null,
        radioEndpoint = null,
    )

fun playlistItem(
    id: String,
    editable: Boolean = true,
) = PlaylistItem(
    id = id,
    title = "Playlist $id",
    author = null,
    songCountText = "2 songs",
    thumbnail = null,
    playEndpoint = null,
    shuffleEndpoint = null,
    radioEndpoint = null,
    isEditable = editable,
)

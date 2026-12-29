/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// Turns what YouTube Music and the library give into cards. The line below a title is the one of
// search/ResultRow.kt (resultSubtitle) and ui/items/ItemCards.kt, sent as its parts.
package app.yumadesktop.brain.topics

import app.yumadesktop.brain.Card
import app.yumadesktop.brain.CardKind
import app.yumadesktop.brain.CardPage
import app.yumadesktop.brain.Click
import app.yumadesktop.brain.LinePart
import app.yumadesktop.data.db.entities.Album
import app.yumadesktop.data.db.entities.Artist
import app.yumadesktop.data.db.entities.LocalItem
import app.yumadesktop.data.db.entities.Playlist
import app.yumadesktop.data.db.entities.Song
import app.yumadesktop.library.ContentFilter
import app.yumadesktop.library.toTrack
import app.yumadesktop.player.Track
import app.yumadesktop.player.TrackArtist
import app.yumadesktop.player.toTrack
import re.muwmix.yuma.innertube.models.AlbumItem
import re.muwmix.yuma.innertube.models.AlbumReleaseType
import re.muwmix.yuma.innertube.models.ArtistItem
import re.muwmix.yuma.innertube.models.PlaylistItem
import re.muwmix.yuma.innertube.models.SongItem
import re.muwmix.yuma.innertube.models.YTItem

/** What the cards of one value are made with: the filter, and the songs/albums/artists to mark. */
internal data class Marks(
    val filter: ContentFilter,
    val liked: Set<String>,
    val downloaded: Set<String>,
    val savedAlbums: Set<String> = emptySet(),
    val subscribedArtists: Set<String> = emptySet(),
    val savedPlaylists: Set<String> = emptySet(),
) {
    fun cards(items: List<YTItem>): List<Card> = filter.apply(items).map(::card)

    fun card(item: YTItem): Card =
        when (item) {
            is SongItem -> song(item.toTrack(), texts(item.artists.joinToString { it.name }, item.album?.name))
            is AlbumItem ->
                open(
                    item.browseId,
                    CardKind.ALBUM,
                    item.title,
                    listOf(LinePart.Word(releaseWord(item.releaseType))) +
                        texts(item.artists?.joinToString { it.name }, item.year?.toString()),
                    item.thumbnail,
                    CardPage.ALBUM,
                    item.explicit,
                    saved = item.browseId in savedAlbums,
                ).copy(artists = item.artists.orEmpty().map { TrackArtist(it.id, it.name) }, link = item.shareLink)
            is ArtistItem ->
                open(
                    item.id,
                    CardKind.ARTIST,
                    item.title,
                    texts(item.subscriberCountText ?: item.monthlyListenerCountText),
                    item.thumbnail,
                    CardPage.ARTIST,
                    saved = item.id in subscribedArtists,
                )
            is PlaylistItem ->
                open(
                    item.id,
                    CardKind.PLAYLIST,
                    item.title,
                    texts(item.author?.name, item.songCountText),
                    item.thumbnail,
                    CardPage.ONLINE_PLAYLIST,
                    saved = item.id in savedPlaylists,
                ).copy(editable = item.isEditable)
        }

    /** A song as a card; a click plays its row from here. */
    fun song(
        track: Track,
        line: List<LinePart> = texts(track.artists),
    ) = Card(
        id = track.id,
        kind = CardKind.SONG,
        title = track.title,
        line = line,
        picture = track.thumbnailUrl,
        explicit = track.explicit,
        liked = track.id in liked,
        downloaded = track.id in downloaded,
        click = Click.Play(track),
    )

    fun songs(songs: List<Song>): List<Card> = songs.filter { filter.allows(it) }.map { song(it.toTrack()) }

    fun local(item: LocalItem): Card =
        when (item) {
            is Song -> song(item.toTrack())
            is Album ->
                open(
                    item.id,
                    CardKind.ALBUM,
                    item.title,
                    texts(item.artists.joinToString { it.name }),
                    item.thumbnailUrl,
                    CardPage.LIBRARY_ALBUM,
                    saved = item.album.bookmarkedAt != null,
                )
            is Artist ->
                open(
                    item.id,
                    CardKind.ARTIST,
                    item.title,
                    listOf(songCount(item.songCount)),
                    item.thumbnailUrl,
                    CardPage.LIBRARY_ARTIST,
                    saved = item.artist.bookmarkedAt != null,
                )
            is Playlist ->
                open(item.id, CardKind.PLAYLIST, item.title, listOf(songCount(item.songCount)), item.thumbnailUrl, CardPage.PLAYLIST)
        }

    private fun open(
        id: String,
        kind: CardKind,
        title: String,
        line: List<LinePart>,
        picture: String?,
        page: CardPage,
        explicit: Boolean = false,
        saved: Boolean = false,
    ) = Card(id, kind, title, line, picture, explicit, liked = false, saved = saved, downloaded = false, click = Click.Open(page, id))

    private fun songCount(count: Int) = LinePart.Word("desktop_song_count", listOf(count.toString()))
}

internal fun texts(vararg parts: String?): List<LinePart> = parts.filterNot { it.isNullOrBlank() }.map { LinePart.Text(it!!) }

internal fun releaseWord(type: AlbumReleaseType) =
    when (type) {
        AlbumReleaseType.ALBUM -> "sort_by_album"
        AlbumReleaseType.SINGLE -> "desktop_release_single"
        AlbumReleaseType.EP -> "ep"
    }

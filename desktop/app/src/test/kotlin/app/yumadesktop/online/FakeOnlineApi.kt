/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.online

import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.HomePage
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

fun fakeSong(
    id: String,
    title: String = "Song $id",
    artist: String = "Artist",
    explicit: Boolean = false,
) = SongItem(
    id = id,
    title = title,
    artists = listOf(Artist(artist, "UC$artist")),
    duration = 200,
    thumbnail = "",
    explicit = explicit,
)

fun fakeAlbum(
    id: String,
    title: String = "Album $id",
) = AlbumItem(
    browseId = "MPRE$id",
    playlistId = "OL$id",
    title = title,
    artists = listOf(Artist("Artist", "UCArtist")),
    year = 2024,
    thumbnail = "",
)

fun fakeArtist(
    id: String,
    name: String = "Artist $id",
) = ArtistItem(
    id = "UC$id",
    title = name,
    thumbnail = "",
    shuffleEndpoint = null,
    radioEndpoint = null,
)

fun fakePlaylist(
    id: String,
    title: String = "Playlist $id",
) = PlaylistItem(
    id = id,
    title = title,
    author = Artist("Someone", null),
    songCountText = "12 songs",
    thumbnail = "",
    playEndpoint = null,
    shuffleEndpoint = null,
    radioEndpoint = null,
)

/** Made-up YouTube Music pages, no network. */
open class FakeOnlineApi : OnlineApi {
    @Volatile
    var offline = false

    @Volatile
    var playlists: List<PlaylistItem> = emptyList()

    /** Every request made, for assertions. */
    val calls = CopyOnWriteArrayList<String>()

    protected fun ask(what: String) {
        calls += what
        if (offline) throw IOException("offline")
    }

    override suspend fun home(
        params: String?,
        continuation: String?,
    ): HomePage {
        ask("home params=$params continuation=$continuation")
        return when {
            continuation != null ->
                HomePage(null, listOf(section("Even more", listOf(fakeAlbum("m1"), fakeAlbum("m2")))), null)
            params != null ->
                HomePage(null, listOf(section("Relaxing", listOf(fakePlaylist("relax", "Slow evening")))), null)
            else ->
                HomePage(
                    chips = listOf(chip("Relax", "p-relax"), chip("Podcasts", "p-podcasts")),
                    sections =
                        listOf(
                            section("Fresh songs", List(8) { fakeSong("f$it", "Fresh $it") }),
                            section(
                                "Albums for you",
                                listOf(fakeAlbum("a1", "Blue Hours"), fakeArtist("x", "The Examples"), fakePlaylist("p1", "Mix one")),
                                more = BrowseEndpoint("FEmusic_more", "more-params"),
                            ),
                            section("Nothing in it", emptyList()),
                        ),
                    continuation = "c1",
                )
        }
    }

    override suspend fun accountPlaylists(): List<PlaylistItem> {
        ask("account playlists")
        return playlists
    }

    private fun chip(
        title: String,
        params: String,
    ) = HomePage.Chip(title, BrowseEndpoint("FEmusic_home", params), null)

    private fun section(
        title: String,
        items: List<moe.rukamori.archivetune.innertube.models.YTItem>,
        more: BrowseEndpoint? = null,
    ) = HomePage.Section(title, null, null, more, items)
}

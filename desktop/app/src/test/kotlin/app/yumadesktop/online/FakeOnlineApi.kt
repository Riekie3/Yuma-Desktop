/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.online

import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.AlbumReleaseType
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.innertube.pages.AlbumPage
import moe.rukamori.archivetune.innertube.pages.ArtistItemsContinuationPage
import moe.rukamori.archivetune.innertube.pages.ArtistItemsPage
import moe.rukamori.archivetune.innertube.pages.ArtistItemsPageLayout
import moe.rukamori.archivetune.innertube.pages.ArtistPage
import moe.rukamori.archivetune.innertube.pages.ArtistSection
import moe.rukamori.archivetune.innertube.pages.ArtistSectionLayout
import moe.rukamori.archivetune.innertube.pages.BrowseResult
import moe.rukamori.archivetune.innertube.pages.ChartsPage
import moe.rukamori.archivetune.innertube.pages.HomePage
import moe.rukamori.archivetune.innertube.pages.MoodAndGenres
import moe.rukamori.archivetune.innertube.pages.PlaylistContinuationPage
import moe.rukamori.archivetune.innertube.pages.PlaylistPage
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

    override suspend fun album(browseId: String): AlbumPage {
        ask("album $browseId")
        val album = fakeAlbum(browseId.removePrefix("MPRE"), "Blue Hours")
        return AlbumPage(
            album = album,
            songs = List(6) { fakeSong("al$it", "Track ${it + 1}") } + fakeSong("rude", "Rude track", explicit = true),
            otherVersions = listOf(fakeAlbum("v2", "Blue Hours (Deluxe)")),
        )
    }

    /** "PLmine" is the account's own playlist; any other is someone else's, in three pages. */
    override suspend fun playlist(playlistId: String): PlaylistPage {
        ask("playlist $playlistId")
        val own = playlistId == "PLmine"
        return PlaylistPage(
            playlist =
                fakePlaylist(playlistId, if (own) "My mix" else "Long list")
                    .copy(isEditable = own, songCountText = if (own) "3 songs" else "10 songs"),
            songs = List(if (own) 3 else 5) { fakeSong("p$it", "Part one $it").copy(setVideoId = "entry$it") },
            songsContinuation = if (own) null else "page-2",
            continuation = null,
        )
    }

    override suspend fun playlistMore(
        continuation: String,
        playlistId: String,
    ): PlaylistContinuationPage {
        ask("playlist more $continuation")
        return when (continuation) {
            "page-2" -> PlaylistContinuationPage(List(3) { fakeSong("q$it", "Part two $it") }, "page-3")
            "page-3" -> PlaylistContinuationPage(List(2) { fakeSong("r$it", "Part three $it") }, "suggestions")
            else -> PlaylistContinuationPage(List(4) { fakeSong("s$it", "Suggested $it") }, null)
        }
    }

    override suspend fun artist(browseId: String): ArtistPage {
        ask("artist $browseId")
        return ArtistPage(
            artist =
                fakeArtist(browseId.removePrefix("UC"), "The Examples").copy(
                    shuffleEndpoint = WatchEndpoint(playlistId = "shuffle-list"),
                    radioEndpoint = WatchEndpoint(playlistId = "radio-list"),
                    subscriberCountText = "1.2M subscribers",
                    channelId = browseId,
                ),
            sections =
                listOf(
                    ArtistSection(
                        "Top songs",
                        List(7) { fakeSong("top$it", "Hit ${it + 1}") },
                        BrowseEndpoint("VLall-songs"),
                        ArtistSectionLayout.LIST,
                    ),
                    ArtistSection(
                        "Albums",
                        listOf(fakeAlbum("one", "First Light"), fakeAlbum("two", "Second Wind")),
                        BrowseEndpoint("MPADall-albums", "p"),
                        ArtistSectionLayout.GRID,
                    ),
                ),
            description = "A made-up band. ".repeat(60),
        )
    }

    override suspend fun artistItems(endpoint: BrowseEndpoint): ArtistItemsPage {
        ask("items ${endpoint.browseId}")
        val songs = endpoint.browseId == "VLall-songs"
        return ArtistItemsPage(
            title = "Everything",
            items = if (songs) List(10) { fakeSong("all$it", "All ${it + 1}") } else List(4) { fakeAlbum("g$it", "Grid $it") },
            continuation = if (songs) "songs-2" else null,
            layout = if (songs) ArtistItemsPageLayout.LIST else ArtistItemsPageLayout.GRID,
        )
    }

    override suspend fun artistItemsMore(continuation: String): ArtistItemsContinuationPage {
        ask("items more $continuation")
        return ArtistItemsContinuationPage(List(5) { fakeSong("more$it", "More ${it + 1}") }, null)
    }

    override suspend fun queue(endpoint: WatchEndpoint): List<SongItem> {
        ask("queue ${endpoint.playlistId}")
        return List(3) { fakeSong("q-${endpoint.playlistId}-$it") }
    }

    override suspend fun accountPlaylists(): List<PlaylistItem> {
        ask("account playlists")
        return playlists
    }

    override suspend fun newReleases(): List<AlbumItem> {
        ask("new releases")
        return listOf(
            fakeAlbum("n1", "Fresh album"),
            fakeAlbum("n2", "Fresh single").copy(releaseType = AlbumReleaseType.SINGLE),
            fakeAlbum("n3", "Other single").copy(releaseType = AlbumReleaseType.SINGLE),
        )
    }

    override suspend fun moods(): List<MoodAndGenres> {
        ask("moods")
        return listOf(
            MoodAndGenres("Moods & moments", listOf(mood("Chill", "p-chill"), mood("Focus", "p-focus"))),
            MoodAndGenres("Genres", listOf(mood("Jazz", "p-jazz"))),
        )
    }

    override suspend fun charts(continuation: String?): ChartsPage {
        ask("charts $continuation")
        return if (continuation == null) {
            ChartsPage(
                listOf(
                    chartRow("Top music videos", List(3) { fakeSong("v$it", "Video ${it + 1}") }),
                    chartRow("Trending", List(8) { fakeSong("t$it", "Trend ${it + 1}") }),
                ),
                "charts-2",
            )
        } else {
            ChartsPage(listOf(chartRow("Top artists", listOf(fakeArtist("c1", "Chart Band")))), null)
        }
    }

    override suspend fun browse(
        browseId: String,
        params: String?,
    ): BrowseResult {
        ask("browse $browseId $params")
        return BrowseResult(
            title = "Chill",
            items =
                listOf(
                    BrowseResult.Item("Chill playlists", listOf(fakePlaylist("c1", "Calm evening"), fakePlaylist("c2", "Rain"))),
                    BrowseResult.Item("Chill songs", List(5) { fakeSong("c$it", "Calm ${it + 1}") }),
                ),
        )
    }

    private fun mood(
        title: String,
        params: String,
    ) = MoodAndGenres.Item(title, 0xFF4CAF50, BrowseEndpoint("FEmusic_moods_and_genres_category", params))

    private fun chartRow(
        title: String,
        items: List<moe.rukamori.archivetune.innertube.models.YTItem>,
    ) = ChartsPage.ChartSection(title, items, ChartsPage.ChartType.TOP)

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

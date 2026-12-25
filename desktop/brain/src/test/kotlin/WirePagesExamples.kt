/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The examples of the pages' messages, for WireFixturesTest.
package app.yumadesktop.brain

import app.yumadesktop.player.Track
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement

internal val pageCommands: List<PageCommand> =
    listOf(
        PageCommand.HomeRefresh,
        PageCommand.HomeChip("Relax"),
        PageCommand.HomeMore,
        PageCommand.SearchInput("made up"),
        PageCommand.SearchFill("made up"),
        PageCommand.SearchSubmit(null),
        PageCommand.SearchTabChosen("albums"),
        PageCommand.SearchRetry,
        PageCommand.SearchMore,
        PageCommand.SearchForget("made up"),
        PageCommand.SearchForgetAll,
        PageCommand.PageRetry("album:MPREmadeup"),
        PageCommand.PageMore("charts"),
        PageCommand.PlaySource("playlist:PLmadeup", -1, shuffle = true),
        PageCommand.PageSave("artist:UCmadeup"),
        PageCommand.NewsRead,
    )

internal val pageWatches: List<PageWatch> =
    listOf(
        PageWatch.Home(20),
        PageWatch.Search(21),
        PageWatch.Album(22, "MPREmadeup"),
        PageWatch.Artist(23, "UCmadeup"),
        PageWatch.ArtistItems(24, "UCmadeup", null),
        PageWatch.OnlinePlaylist(25, "PLmadeup"),
        PageWatch.SpotifyPlaylist(26, "madeup"),
        PageWatch.Explore(27),
        PageWatch.NewReleases(28),
        PageWatch.Charts(29),
        PageWatch.Browse(30, "FEmusic_madeup", "ggMPmadeup", "Relax"),
        PageWatch.News(31),
        PageWatch.NewsArticle(32, "one"),
    )

/** The value of each topic in [pageWatches], by its name. */
internal fun pageTopicValues(track: Track): Map<String, JsonElement> {
    val card =
        Card(
            id = track.id,
            kind = CardKind.SONG,
            title = track.title,
            line = listOf(LinePart.Text(track.artists)),
            picture = null,
            explicit = false,
            liked = false,
            downloaded = false,
            click = Click.Play(track),
        )
    val target = Target("browse", "FEmusic_madeup", null, "Relax")
    val row = RowValue(LinePart.Text("A Made-up Row"), null, null, round = false, asSongs = true, items = listOf(card), more = target)

    fun <T> page(
        serializer: KSerializer<T>,
        value: T,
    ): JsonElement =
        wireJson.encodeToJsonElement(
            PageValue.serializer(serializer),
            PageValue(loading = false, failed = false, loadingMore = true, value = value),
        )

    val rows = page(RowsValue.serializer(), RowsValue(listOf(row), hasMore = true))
    return mapOf(
        "home" to
            page(
                HomeValue.serializer(),
                HomeValue(
                    listOf(ChipValue("Relax", false)),
                    listOf(card),
                    emptyList(),
                    emptyList(),
                    emptyList(),
                    listOf(row),
                    listOf(row),
                    hasMore = true,
                ),
            ),
        "search" to
            page(
                SearchValue.serializer(),
                SearchValue("made", 1, "made", "songs", true, listOf("made up"), listOf("older"), listOf(card), false, true),
            ),
        "album" to
            page(
                AlbumValue.serializer(),
                AlbumValue(
                    "A Made-up Album",
                    null,
                    listOf(ArtistName("UCmadeup", "The Invented Band")),
                    "sort_by_album",
                    2024,
                    listOf(card),
                    225,
                    emptyList(),
                    saved = false,
                    link = "https://example.invalid/album",
                ),
            ),
        "artist" to
            page(
                ArtistValue.serializer(),
                ArtistValue(
                    "The Invented Band",
                    null,
                    listOf("12 subscribers"),
                    "Made up.",
                    subscribed = true,
                    link = "https://example.invalid/artist",
                    canPlay = true,
                    canShuffle = true,
                    hasRadio = false,
                    busy = false,
                    library = listOf(card),
                    sections = listOf(row),
                ),
            ),
        "artist_items" to page(ItemsValue.serializer(), ItemsValue(listOf(card), songs = true, hasMore = false)),
        "online_playlist" to
            page(
                OnlinePlaylistValue.serializer(),
                OnlinePlaylistValue(
                    "A Made-up Playlist",
                    null,
                    listOf("Someone"),
                    null,
                    listOf(card),
                    hasMore = false,
                    editable = false,
                    saved = true,
                    hasRadio = true,
                    busy = false,
                    link = "https://example.invalid/playlist",
                ),
            ),
        "spotify_playlist" to
            page(
                SpotifyPlaylistValue.serializer(),
                SpotifyPlaylistValue(listOf(SpotifyRow("one", "A Song", "A Band", null, false, 200_000)), nothingFound = false),
            ),
        "explore" to
            page(
                ExploreValue.serializer(),
                ExploreValue(listOf(MoodGroupValue(LinePart.Word("desktop_moods"), listOf(MoodValue("Relax", "#FF336699", target))))),
            ),
        "new_releases" to page(ReleasesValue.serializer(), ReleasesValue(listOf(ReleaseValue("single", card)))),
        "charts" to rows,
        "browse" to rows,
        "news" to
            page(
                NewsValue.serializer(),
                NewsValue(
                    listOf(NewsItemValue("one", "News", "Made up.", emptyList(), true, "Someone", 1_790_000_000)),
                    unread = true,
                ),
            ),
        "news_article" to page(ArticleValue.serializer(), ArticleValue("# Made up")),
    )
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// Home, search and the online pages (R1.5), with what ui/home, ui/online, ui/news and the
// search screen did around the loaders. What was loaded stays in the loaders, not in the topics.
package app.yumadesktop.brain.topics

import app.yumadesktop.brain.AlbumValue
import app.yumadesktop.brain.App
import app.yumadesktop.brain.ArticleValue
import app.yumadesktop.brain.ArtistName
import app.yumadesktop.brain.ArtistValue
import app.yumadesktop.brain.Card
import app.yumadesktop.brain.ChipValue
import app.yumadesktop.brain.ExploreValue
import app.yumadesktop.brain.HomeValue
import app.yumadesktop.brain.ItemsValue
import app.yumadesktop.brain.LinePart
import app.yumadesktop.brain.MoodGroupValue
import app.yumadesktop.brain.MoodValue
import app.yumadesktop.brain.NewsItemValue
import app.yumadesktop.brain.NewsValue
import app.yumadesktop.brain.PageCommand
import app.yumadesktop.brain.PageValue
import app.yumadesktop.brain.PageWatch
import app.yumadesktop.brain.OnlinePlaylistValue
import app.yumadesktop.brain.ReleaseValue
import app.yumadesktop.brain.ReleasesValue
import app.yumadesktop.brain.RowValue
import app.yumadesktop.brain.RowsValue
import app.yumadesktop.brain.SavedPlaylistValue
import app.yumadesktop.brain.SearchValue
import app.yumadesktop.brain.SpotifyRow
import app.yumadesktop.brain.SpotifyPlaylistValue
import app.yumadesktop.brain.Target
import app.yumadesktop.brain.wireJson
import app.yumadesktop.download.DownloadStore
import app.yumadesktop.library.Library
import app.yumadesktop.library.toTrack
import app.yumadesktop.news.NewsController
import app.yumadesktop.news.NewsItem
import app.yumadesktop.online.HomeController
import app.yumadesktop.online.Load
import app.yumadesktop.online.OnlineApi
import app.yumadesktop.online.OnlinePages
import app.yumadesktop.online.PageLoader
import app.yumadesktop.online.valueOrNull
import app.yumadesktop.platform.Log
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.QueueFiller
import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.player.Track
import app.yumadesktop.player.toTrack
import app.yumadesktop.search.ResultPage
import app.yumadesktop.search.SearchController
import app.yumadesktop.search.SearchTab
import app.yumadesktop.spotify.SpotifyMatcher
import app.yumadesktop.spotify.SpotifySong
import app.yumadesktop.ui.online.ItemList
import app.yumadesktop.ui.online.PlaylistData
import app.yumadesktop.ui.online.SONGS_SHOWN
import app.yumadesktop.ui.online.TOP_VIDEOS
import app.yumadesktop.ui.online.allSongs
import app.yumadesktop.ui.online.chartRows
import app.yumadesktop.ui.online.firstPart
import app.yumadesktop.ui.online.newReleasesInOrder
import app.yumadesktop.ui.online.nextOf
import app.yumadesktop.ui.online.parts
import app.yumadesktop.ui.online.topSongs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import re.muwmix.yuma.innertube.models.BrowseEndpoint
import re.muwmix.yuma.innertube.models.SongItem
import re.muwmix.yuma.innertube.models.YTItem
import re.muwmix.yuma.innertube.pages.AlbumPage
import re.muwmix.yuma.innertube.pages.ArtistPage
import re.muwmix.yuma.innertube.pages.ArtistSection
import re.muwmix.yuma.innertube.pages.BrowseResult
import re.muwmix.yuma.innertube.pages.ChartsPage
import re.muwmix.yuma.innertube.pages.HomePage
import re.muwmix.yuma.innertube.pages.MoodAndGenres

private const val TAG = "pages"

/** After this many pages in a row with nothing to show, a search stops asking. */
private const val MAX_BARREN_PAGES = 4

/** What of Spotify the pages use: one playlist's songs. */
internal fun interface SpotifyReader {
    suspend fun songs(playlistId: String): List<SpotifySong>
}

internal class PageTopics(
    private val app: App,
) {
    private val api by lazy { app.koin.get<OnlineApi>() }
    private val pages by lazy { app.koin.get<OnlinePages>() }
    private val home by lazy { app.koin.get<HomeController>() }
    private val search by lazy { app.koin.get<SearchController>() }
    private val news by lazy { app.koin.get<NewsController>() }
    private val library by lazy { app.koin.get<Library>() }
    private val filler by lazy { app.koin.get<QueueFiller>() }
    private val player by lazy { app.koin.get<PlayerController>() }

    /** Pages whose buttons are waiting for songs. */
    private val busy = MutableStateFlow<Set<String>>(emptySet())

    /** Spotify lists none of whose songs were found. */
    private val notFound = MutableStateFlow<Set<String>>(emptySet())

    /**
     * The loader each page was last watched with. After another account or language the pages are
     * forgotten, but a page on screen keeps its own, and its buttons must act on that one.
     */
    private val watched =
        object : LinkedHashMap<String, PageLoader<*>>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PageLoader<*>>?): Boolean = size > 30
        }

    private fun <T> keep(
        key: String,
        loader: PageLoader<T>,
    ): PageLoader<T> {
        synchronized(watched) { watched[key] = loader }
        return loader
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> onScreen(
        key: String,
        fetch: () -> PageLoader<T>,
    ): PageLoader<T> = synchronized(watched) { watched[key] as PageLoader<T>? } ?: fetch()

    private val marks: Flow<Marks> by lazy {
        combine(
            library.contentFilter.filterNotNull(),
            library.likes.likedIds,
            app.koin.get<DownloadStore>().downloadedIds.onStart { emit(emptySet()) },
            library.bookmarks.savedAlbumIds.onStart { emit(emptySet()) },
            library.bookmarks.subscribedArtistIds.onStart { emit(emptySet()) },
            ::Marks,
        ).combine(library.bookmarks.savedPlaylistIds) { marks, playlists -> marks.copy(savedPlaylists = playlists) }
    }

    fun values(watch: PageWatch): Flow<JsonElement> {
        pageKey(watch)?.let(::forget)
        return when (watch) {
            is PageWatch.Home -> homeValues()
            is PageWatch.Search -> searchValues()
            is PageWatch.Album -> album(watch.id)
            is PageWatch.Artist -> artist(watch.id)
            is PageWatch.ArtistItems -> artistItems("items:${watch.id}|${watch.params.orEmpty()}")
            is PageWatch.OnlinePlaylist -> playlist(watch.id)
            is PageWatch.SpotifyPlaylist -> spotify(watch.id)
            is PageWatch.Explore -> explore()
            is PageWatch.NewReleases -> newReleases()
            is PageWatch.Charts -> charts()
            is PageWatch.Browse -> browse("browse:${watch.id}|${watch.params.orEmpty()}", watch.title)
            is PageWatch.News -> newsValues()
            is PageWatch.NewsArticle -> article(watch.id)
        }
    }

    /** The name of the page a watch is about; none for those without a loader of their own. */
    private fun pageKey(watch: PageWatch): String? =
        when (watch) {
            is PageWatch.Home, is PageWatch.Search -> null
            is PageWatch.Album -> "album:${watch.id}"
            is PageWatch.Artist -> "artist:${watch.id}"
            is PageWatch.ArtistItems -> "items:${watch.id}|${watch.params.orEmpty()}"
            is PageWatch.OnlinePlaylist -> "playlist:${watch.id}"
            is PageWatch.SpotifyPlaylist -> "spotify:${watch.id}"
            is PageWatch.Explore -> "explore"
            is PageWatch.NewReleases -> "new_releases"
            is PageWatch.Charts -> "charts"
            is PageWatch.Browse -> "browse:${watch.id}|${watch.params.orEmpty()}"
            is PageWatch.News -> "news"
            is PageWatch.NewsArticle -> "article:${watch.id}"
        }

    fun command(command: PageCommand) {
        when (command) {
            PageCommand.HomeRefresh -> home.refresh()
            is PageCommand.HomeChip -> home.feed.value.chips.firstOrNull { it.title == command.title }?.let(home::select)
            PageCommand.HomeMore -> home.loadMore()
            is PageCommand.SearchInput -> search.onInput(command.text)
            is PageCommand.SearchFill -> search.fill(command.text)
            is PageCommand.SearchSubmit -> command.text?.let { search.submit(it) } ?: search.submit()
            is PageCommand.SearchTabChosen ->
                SearchTab.entries.firstOrNull { it.name.equals(command.tab, ignoreCase = true) }?.let(search::selectTab)
            PageCommand.SearchRetry -> search.retry()
            PageCommand.SearchMore -> search.loadMore()
            is PageCommand.SearchForget -> search.removeFromHistory(command.query)
            PageCommand.SearchForgetAll -> search.clearHistory()
            is PageCommand.PageRetry -> loader(command.page)?.load()
            is PageCommand.PageMore -> more(command.page)
            is PageCommand.PlaySource -> play(command.source, command.index, command.shuffle)
            is PageCommand.PageSave -> save(command.page)
            PageCommand.NewsRead -> news.markAllRead()
        }
    }

    // The loaders.

    private fun albumPage(id: String) = onScreen("album:$id") { pages.page("album:$id") { api.album(id) } }

    private fun artistPage(id: String) = onScreen("artist:$id") { pages.page("artist:$id") { api.artist(id) } }

    private fun playlistPage(id: String): PageLoader<PlaylistData> =
        onScreen("playlist:$id") { pages.page("playlist:$id") { api.firstPart(id) } }

    private fun itemsPage(key: String): PageLoader<ItemList> =
        onScreen(key) {
            pages.page(key) {
                val page = api.artistItems(endpoint(key))
                ItemList(page.items.distinctBy { it.id }, page.continuation)
            }
        }

    private fun spotifyPage(id: String) =
        onScreen("spotify:$id") { pages.page("spotify:$id") { app.koin.get<SpotifyReader>().songs(id) } }

    private fun chartsPage() = onScreen("charts") { pages.page("charts") { api.charts() } }

    private fun browsePage(key: String) =
        onScreen(key) { endpoint(key).let { at -> pages.page(key) { api.browse(at.browseId, at.params) } } }

    private fun moodsPage() = onScreen("explore") { pages.page("moods") { api.moods() } }

    private fun releasesPage() = onScreen("new_releases") { pages.page("new-releases") { api.newReleases() } }

    /** "items:ID|params" or "browse:ID|params". */
    private fun endpoint(key: String): BrowseEndpoint {
        val rest = key.substringAfter(':')
        return BrowseEndpoint(rest.substringBefore('|'), rest.substringAfter('|', "").ifEmpty { null })
    }

    private fun loader(key: String): PageLoader<*>? {
        val id = key.substringAfter(':')
        return when (key.substringBefore(':')) {
            "album" -> albumPage(id)
            "artist" -> artistPage(id)
            "playlist" -> playlistPage(id)
            "items" -> itemsPage(key)
            "spotify" -> spotifyPage(id)
            "explore" -> moodsPage()
            "new_releases" -> releasesPage()
            "charts" -> chartsPage()
            "browse" -> browsePage(key)
            "news" -> news.feed
            "article" -> news.article(id)
            else -> null.also { Log.w(TAG, "An unknown page") }
        }
    }

    private fun more(key: String) {
        when (key.substringBefore(':')) {
            "playlist" -> playlistPage(key.substringAfter(':')).let { loader ->
                if (loader.state.value.valueOrNull?.continuation != null) loader.extend { api.nextOf(it) }
            }
            "items" -> moreItems(itemsPage(key))
            "charts" ->
                chartsPage().let { loader ->
                    if (loader.state.value.valueOrNull?.continuation != null) {
                        loader.extend { before ->
                            val next = before.continuation ?: return@extend before
                            val more = api.charts(next)
                            // A part that adds nothing ends the page.
                            ChartsPage(before.sections + more.sections, more.continuation.takeIf { more.sections.isNotEmpty() })
                        }
                    }
                }
        }
    }

    private fun moreItems(loader: PageLoader<ItemList>) {
        if (loader.state.value.valueOrNull?.continuation == null) return
        loader.extend { before ->
            val next = before.continuation ?: return@extend before
            val page = api.artistItemsMore(next)
            val items = (before.items + page.items).distinctBy { it.id }
            // A page that adds nothing ends the list, so it is not asked for again and again.
            ItemList(items, page.continuation.takeIf { items.size > before.items.size })
        }
    }

    // The values.

    private fun <T> encode(
        serializer: KSerializer<T>,
        value: PageValue<T>,
    ): JsonElement = wireJson.encodeToJsonElement(PageValue.serializer(serializer), value)

    /** A loader's page as a topic. A page that failed before is tried again when it is opened again. */
    private fun <T, V, X> loaded(
        key: String,
        loader: PageLoader<T>,
        serializer: KSerializer<V>,
        extra: Flow<X>,
        make: suspend Marks.(T, X) -> V,
    ): Flow<JsonElement> {
        keep(key, loader)
        if (loader.state.value is Load.Failed) loader.load()
        return combine(loader.state, loader.extending, marks, extra) { state, more, known, other ->
            val value = (state as? Load.Ready)?.let { known.make(it.value, other) }
            encode(serializer, PageValue(state is Load.Loading, state is Load.Failed, more, value))
        }
    }

    private fun <T, V> loaded(
        key: String,
        loader: PageLoader<T>,
        serializer: KSerializer<V>,
        make: suspend Marks.(T) -> V,
    ): Flow<JsonElement> = loaded(key, loader, serializer, flow { emit(Unit) }) { page, _ -> make(page) }

    /** A new watch takes the page as it is now, not the one kept from before. */
    private fun forget(key: String) {
        synchronized(watched) { watched.remove(key) }
    }

    private fun homeValues(): Flow<JsonElement> {
        home.show()
        val feeds = combine(home.feed, home.shelves, home.similar, home.accountPlaylists) { a, b, c, d -> Feeds(a, b, c, d) }
        return combine(feeds, marks) { now, known ->
            val feed = now.feed
            val plain = feed.selected == null
            val value =
                HomeValue(
                    chips = feed.chips.map { ChipValue(it.title, it.title == feed.selected?.title) },
                    quickPicks = if (plain) known.songs(now.shelves.quickPicks) else emptyList(),
                    keepListening = if (plain) now.shelves.keepListening.map(known::local) else emptyList(),
                    accountPlaylists = if (plain) now.playlists.map(known::card) else emptyList(),
                    forgotten = if (plain) known.songs(now.shelves.forgottenFavorites) else emptyList(),
                    similar =
                        if (!plain) {
                            emptyList()
                        } else {
                            now.similar.mapNotNull { shelf ->
                                val items = known.cards(shelf.items)
                                if (items.isEmpty()) {
                                    null
                                } else {
                                    RowValue(LinePart.Text(shelf.title), null, shelf.picture, shelf.round, false, items, null)
                                }
                            }
                        },
                    sections = feed.sections.mapNotNull { known.section(it) },
                    hasMore = feed.continuation != null,
                )
            encode(HomeValue.serializer(), PageValue(feed.loading, feed.failed, feed.loadingMore, value))
        }
    }

    private data class Feeds(
        val feed: app.yumadesktop.online.HomeFeed,
        val shelves: app.yumadesktop.online.HomeShelves,
        val similar: List<app.yumadesktop.online.SimilarShelf>,
        val playlists: List<re.muwmix.yuma.innertube.models.PlaylistItem>,
    )

    /** One row from YouTube Music. Rows that are only songs show as a block of songs. */
    private fun Marks.section(section: HomePage.Section): RowValue? {
        val items = filter.apply(section.items)
        if (items.isEmpty()) return null
        return RowValue(
            title = LinePart.Text(section.title),
            label = section.label,
            picture = section.thumbnail,
            round = true,
            asSongs = items.size > 3 && items.all { it is SongItem },
            items = items.map(::card),
            more = section.endpoint?.let { target(it, section.title) },
        )
    }

    /** As `BrowseEndpoint.screen` in ui/items/PageActions.kt. */
    private fun target(
        endpoint: BrowseEndpoint,
        title: String,
    ): Target {
        val id = endpoint.browseId
        return when {
            id.startsWith("MPRE") -> Target("album", id, null, title)
            endpoint.isArtistEndpoint || id.startsWith("UC") && endpoint.params == null -> Target("artist", id, null, title)
            id.startsWith("VL") -> Target("online_playlist", id.removePrefix("VL"), null, title)
            else -> Target("browse", id, endpoint.params, title)
        }
    }

    /** The search page's results: how many pages in a row showed nothing. */
    private class Barren {
        var page: ResultPage? = null
        var key: Any? = null
        var shown = 0
        var count = 0

        fun after(
            latest: ResultPage,
            visible: Int,
            of: Any,
        ): Int {
            if (of != key) {
                key = of
                page = null
                shown = 0
                count = 0
            }
            if (latest !== page) {
                count = if (visible > shown) 0 else count + 1
                page = latest
                shown = visible
            }
            return count
        }
    }

    private fun searchValues(): Flow<JsonElement> {
        val barren = Barren()
        return combine(search.state, search.recent, marks) { state, recent, known ->
            val tab = state.current
            val page = tab.page
            val items = page?.let { known.cards(it.items) }.orEmpty()
            var more = false
            if (page != null) {
                more = page.next.isNotEmpty() &&
                    barren.after(page, items.size, Triple(state.query, state.tab, known.filter)) < MAX_BARREN_PAGES
                // Nothing left to show after the filter: the next page is asked for by itself.
                if (more && items.isEmpty() && !tab.moreFailed) search.loadMore()
            }
            val waiting = state.showResults && !tab.failed && (page == null || items.isEmpty() && more && !tab.moreFailed)
            encode(
                SearchValue.serializer(),
                PageValue(
                    loading = waiting,
                    failed = tab.failed,
                    loadingMore = tab.loadingMore,
                    value =
                        SearchValue(
                            input = state.input,
                            inputRevision = state.inputRevision,
                            query = state.query,
                            tab = state.tab.name.lowercase(),
                            showResults = state.showResults,
                            suggestions = state.suggestions.distinct(),
                            recent = recent,
                            items = items,
                            moreFailed = tab.moreFailed,
                            hasMore = more,
                        ),
                ),
            )
        }
    }

    private fun albumTracks(
        page: AlbumPage,
        known: Marks,
    ): List<Track> =
        known.filter.apply(page.songs).map { song ->
            val track = song.toTrack()
            // Songs on an album's page need not say which album they are on.
            track.copy(albumId = track.albumId ?: page.album.browseId, albumName = track.albumName ?: page.album.title)
        }

    private fun album(id: String): Flow<JsonElement> =
        loaded("album:$id", albumPage(id), AlbumValue.serializer(), library.bookmarks.albumSaved(id)) { page, saved ->
            val album = page.album
            val tracks = albumTracks(page, this)
            AlbumValue(
                title = album.title,
                picture = album.thumbnail,
                artists = album.artists.orEmpty().map { ArtistName(it.id, it.name) },
                kind = releaseWord(album.releaseType),
                year = album.year,
                songs = tracks.map { song(it) },
                seconds = tracks.sumOf { it.durationSeconds ?: 0 },
                otherVersions = cards(page.otherVersions),
                saved = saved,
                link = album.shareLink,
            )
        }

    private fun Marks.sections(page: ArtistPage): List<ArtistSection> =
        page.sections.mapNotNull { section ->
            val items = filter.apply(section.items)
            if (items.isEmpty()) null else section.copy(items = items)
        }

    private fun artist(id: String): Flow<JsonElement> {
        val own = combine(library.bookmarks.artistSaved(id), library.browse.artistSongs(id), busy, ::Triple)
        return loaded("artist:$id", artistPage(id), ArtistValue.serializer(), own) { page, (subscribed, songs, waiting) ->
            val artist = page.artist
            val sections = sections(page)
            val top = topSongs(sections)
            ArtistValue(
                title = artist.title,
                picture = artist.thumbnail,
                numbers = listOfNotNull(artist.subscriberCountText, artist.monthlyListenerCountText).filter { it.isNotBlank() },
                description = page.description?.takeIf { it.isNotBlank() },
                subscribed = subscribed,
                link = artist.shareLink,
                canPlay = artist.playEndpoint != null || top.isNotEmpty(),
                canShuffle = artist.shuffleEndpoint != null || top.isNotEmpty(),
                hasRadio = artist.radioEndpoint != null,
                busy = "artist:$id" in waiting,
                library = songs.take(SONGS_SHOWN).map { song(it.toTrack()) },
                sections =
                    sections.map { section ->
                        val onlySongs = section.items.all { it is SongItem }
                        val items = if (onlySongs) section.items.take(SONGS_SHOWN) else section.items
                        RowValue(
                            title = LinePart.Text(section.title),
                            label = null,
                            picture = null,
                            round = false,
                            asSongs = onlySongs,
                            items = items.map(::card),
                            more = section.moreEndpoint?.let { Target("artist_items", it.browseId, it.params, section.title) },
                        )
                    },
            )
        }
    }

    private fun artistItems(key: String): Flow<JsonElement> {
        val loader = itemsPage(key)
        var askedAfter: ItemList? = null
        return loaded(key, loader, ItemsValue.serializer()) { list ->
            val items = filter.apply(list.items)
            // Nothing left to show after the filter: the next page is asked for by itself, once
            // for each list, so that a failing page is not asked for again and again.
            if (items.isEmpty() && askedAfter !== list) {
                askedAfter = list
                moreItems(loader)
            }
            ItemsValue(items.map(::card), items.all { it is SongItem }, list.continuation != null)
        }
    }

    private fun playlist(id: String): Flow<JsonElement> {
        val own = combine(library.playlists.savedCopy(id), busy, ::Pair)
        return loaded("playlist:$id", playlistPage(id), OnlinePlaylistValue.serializer(), own) { data, (copy, waiting) ->
            val playlist = data.playlist
            OnlinePlaylistValue(
                title = playlist.title,
                picture = playlist.thumbnail,
                about = listOfNotNull(playlist.author?.name, playlist.songCountText).filter { it.isNotBlank() },
                description = playlist.description?.takeIf { it.isNotBlank() },
                songs = filter.apply(data.songs).map { song(it.toTrack()) },
                hasMore = data.continuation != null,
                editable = playlist.isEditable,
                saved = copy != null,
                hasRadio = playlist.radioEndpoint != null,
                busy = "playlist:$id" in waiting,
                link = playlist.shareLink,
            )
        }
    }

    private fun spotify(id: String): Flow<JsonElement> =
        loaded("spotify:$id", spotifyPage(id), SpotifyPlaylistValue.serializer(), notFound) { songs, none ->
            SpotifyPlaylistValue(
                songs.map { SpotifyRow(it.id, it.title, it.artists.joinToString(), it.imageUrl, it.explicit, it.durationMs) },
                id in none,
            )
        }

    private fun explore(): Flow<JsonElement> =
        loaded("explore", moodsPage(), ExploreValue.serializer()) { groups: List<MoodAndGenres> ->
            ExploreValue(
                groups.filter { it.items.isNotEmpty() }.map { group ->
                    MoodGroupValue(
                        if (group.title.isBlank()) LinePart.Word("mood_and_genres") else LinePart.Text(group.title),
                        group.items.map { MoodValue(it.title, "#%08X".format(it.stripeColor.toInt()), target(it.endpoint, it.title)) },
                    )
                },
            )
        }

    private fun newReleases(): Flow<JsonElement> {
        // The first answer is kept, so the grid does not jump around while songs play.
        val known = flow { emit(library.database.allArtistsByPlayTime().first()) }
        return loaded("new_releases", releasesPage(), ReleasesValue.serializer(), known) { albums, artists ->
            ReleasesValue(
                newReleasesInOrder(filter.apply(albums), artists).map { ReleaseValue(it.releaseType.name.lowercase(), card(it)) },
            )
        }
    }

    private fun Marks.row(
        title: LinePart,
        items: List<YTItem>,
        asCards: Boolean = false,
    ) = RowValue(title, null, null, false, !asCards && items.all { it is SongItem }, items.map(::card), null)

    private fun charts(): Flow<JsonElement> =
        loaded("charts", chartsPage(), RowsValue.serializer()) { page ->
            val rows =
                chartRows(page, filter, "").map {
                    val title =
                        when (it.title) {
                            "" -> LinePart.Word("charts")
                            TOP_VIDEOS -> LinePart.Word("top_music_videos")
                            else -> LinePart.Text(it.title)
                        }
                    row(title, it.items, it.asCards)
                }
            RowsValue(rows, page.continuation != null)
        }

    private fun browse(
        key: String,
        screenTitle: String,
    ): Flow<JsonElement> =
        loaded(key, browsePage(key), RowsValue.serializer()) { result: BrowseResult ->
            val rows =
                result.items.mapNotNull { group ->
                    val items = filter.apply(group.items).distinctBy { it.id }
                    if (items.isEmpty()) null else row(LinePart.Text(group.title ?: screenTitle), items)
                }
            RowsValue(rows, hasMore = false)
        }

    private fun newsValues(): Flow<JsonElement> {
        val feed = news.feed
        return loaded("news", feed, NewsValue.serializer(), news.unread.onStart { emit(false) }) { items: List<NewsItem>, unread ->
            NewsValue(
                items.map {
                    NewsItemValue(it.stableKey, it.title, it.description, it.imageUrls, it.important, it.author, it.timestamp)
                },
                unread,
            )
        }
    }

    private fun article(id: String): Flow<JsonElement> = loaded("article:$id", news.article(id), ArticleValue.serializer()) { ArticleValue(it) }

    // The buttons.

    /** The songs of a "play" button, or of one that needs the whole list first. */
    private fun play(
        source: String,
        index: Int,
        shuffle: Boolean,
    ) {
        val kind = source.substringBefore(':')
        val id = source.substringAfter(':')
        fun start(tracks: List<Track>) {
            if (tracks.isEmpty()) return
            if (shuffle) player.play(tracks.shuffled(), PlayerController.FROM_START) else player.play(tracks, index)
        }
        when (kind) {
            "album" -> fromPage("album:$id", albumPage(id)) { page -> start(albumTracks(page, filtered())) }
            "artist", "artist_radio" ->
                fromPage("artist:$id", artistPage(id)) { page ->
                    val known = filtered()
                    val top = topSongs(known.sections(page))
                    val radio = kind == "artist_radio"
                    val artist = page.artist
                    val at = if (radio) artist.radioEndpoint else if (shuffle) artist.shuffleEndpoint else artist.playEndpoint
                    val fallback = if (shuffle) top.shuffled() else top
                    val found =
                        if (at == null) {
                            emptyList()
                        } else {
                            try {
                                api.queue(at).map { it.toTrack() }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w(TAG, "Could not read the artist's queue: ${e.javaClass.simpleName}")
                                emptyList()
                            }
                        }
                    val tracks = found.ifEmpty { fallback }
                    if (tracks.isNotEmpty()) player.play(tracks, PlayerController.FROM_START)
                }
            "playlist" ->
                fromPage("playlist:$id", playlistPage(id)) { data ->
                    val filter = library.currentFilter()
                    if (shuffle) {
                        start(filter.apply(api.allSongs(data)).map { it.toTrack() })
                    } else {
                        filler.play(api.parts(data, filter), index)
                    }
                }
            "playlist_radio" ->
                fromPage("playlist:$id", playlistPage(id)) { data ->
                    data.playlist.radioEndpoint?.let { radio -> filler.play(flow { emit(api.queue(radio).map { it.toTrack() }) }) }
                }
            "items" ->
                fromPage(source, itemsPage(source)) { list ->
                    start(filtered().filter.apply(list.items).filterIsInstance<SongItem>().map { it.toTrack() })
                }
            "spotify" ->
                fromPage("spotify:$id", spotifyPage(id)) { songs ->
                    notFound.update { it - id }
                    val list = if (shuffle) songs.shuffled() else songs.drop(index.coerceAtLeast(0))
                    filler.play(app.koin.get<SpotifyMatcher>().parts(list), onNothing = { notFound.update { it + id } })
                }
            else -> Log.w(TAG, "An unknown source")
        }
    }

    private suspend fun filtered() = Marks(library.currentFilter(), emptySet(), emptySet())

    /** Does [work] with a loaded page, marking the page busy meanwhile; a page not loaded does nothing. */
    private fun <T> fromPage(
        key: String,
        loader: PageLoader<T>,
        work: suspend (T) -> Unit,
    ) {
        val value = loader.state.value.valueOrNull ?: return
        if (key in busy.value) return
        busy.update { it + key }
        app.scope.launch {
            try {
                work(value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not read the songs of a page: ${e.javaClass.simpleName}")
            } finally {
                busy.update { it - key }
            }
        }
    }

    /** Every song of a page, for "add all to queue" and "download all". */
    suspend fun allSongs(key: String): List<Track> {
        val id = key.substringAfter(':')
        val known = filtered()
        return when (key.substringBefore(':')) {
            "album" -> albumTracks(read(albumPage(id)), known)
            "playlist" -> known.filter.apply(api.allSongs(read(playlistPage(id)))).map { it.toTrack() }
            "items" -> known.filter.apply(read(itemsPage(key)).items).filterIsInstance<SongItem>().map { it.toTrack() }
            // The menus of ui/items/Menus.kt. An artist's songs are the ones the page lists first.
            "artist" ->
                read(artistPage(id))
                    .sections
                    .firstNotNullOfOrNull { section -> section.items.filterIsInstance<SongItem>().ifEmpty { null } }
                    .orEmpty()
                    .let(known.filter::apply)
                    .map { it.toTrack() }
            "library_album" -> library.browse.albumSongs(id).first().map { it.toTrack() }
            "library_artist" -> library.browse.artistSongs(id).first().map { it.toTrack() }
            "library_playlist" -> library.playlists.songs(id).first().map { it.song.toTrack() }
            "spotify_song" -> {
                val song = read(spotifyPage(id.substringBefore('/'))).first { it.id == id.substringAfter('/') }
                listOfNotNull(app.koin.get<SpotifyMatcher>().match(song))
            }
            else -> error("No songs there")
        }
    }

    /** Saves all songs of an editable online playlist to the library and returns its local id and title. */
    suspend fun editOnlinePlaylist(id: String): SavedPlaylistValue {
        val key = "playlist:$id"
        busy.update { it + key }
        return try {
            val data = read(playlistPage(id))
            val savedId = library.playlists.saveOnline(data.playlist, api.allSongs(data))
            SavedPlaylistValue(savedId, data.playlist.title)
        } finally {
            busy.update { it - key }
        }
    }

    /** The page's value, fetched first when it is not there. */
    private suspend fun <T> read(loader: PageLoader<T>): T {
        if (loader.state.value is Load.Failed) loader.load()
        return when (val state = loader.state.first { it !is Load.Loading }) {
            is Load.Ready -> state.value
            is Load.Failed -> throw state.error
            Load.Loading -> error("Still loading")
        }
    }

    /** Saves or removes a page: from its own button, or from the menu of a card before it was ever read. */
    private fun save(key: String) {
        val id = key.substringAfter(':')
        val kind = key.substringBefore(':')
        if (kind != "album" && kind != "artist" && kind != "playlist") return
        if (key in busy.value) return
        busy.update { it + key }
        app.scope.launch {
            try {
                when (kind) {
                    "album" -> library.bookmarks.toggleAlbum(read(albumPage(id)))
                    "artist" -> library.bookmarks.toggleArtist(read(artistPage(id)).artist)
                    else -> {
                        val saved = library.playlists.savedCopy(id).first()
                        if (saved != null) {
                            library.playlists.removeSaved(saved.playlist)
                        } else {
                            val data = read(playlistPage(id))
                            library.playlists.saveOnline(data.playlist, api.allSongs(data))
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not save a page: ${e.javaClass.simpleName}")
                app.koin.get<Notices>().show(Notice.SongsNotRead)
            } finally {
                busy.update { it - key }
            }
        }
    }
}

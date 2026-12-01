/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */
// Ported from app/src/main/kotlin/moe/rukamori/archivetune/home/ (feed, quickpicks and
// recommendations) @ 525b6cf, without the Android view model, feed cache and AI filter.
package app.yumadesktop.online

import app.yumadesktop.data.db.entities.LocalItem
import app.yumadesktop.data.db.entities.Song
import app.yumadesktop.library.ContentFilter
import app.yumadesktop.library.Library
import app.yumadesktop.platform.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.pages.HomePage
import java.time.LocalDateTime
import java.time.ZoneOffset

/** The feed from YouTube Music: filter chips and rows of songs, albums, playlists. */
data class HomeFeed(
    val loading: Boolean = true,
    val failed: Boolean = false,
    val chips: List<HomePage.Chip> = emptyList(),
    val selected: HomePage.Chip? = null,
    val sections: List<HomePage.Section> = emptyList(),
    val continuation: String? = null,
    val loadingMore: Boolean = false,
)

/** The rows made from what was played on this computer. */
data class HomeShelves(
    val quickPicks: List<Song> = emptyList(),
    val keepListening: List<LocalItem> = emptyList(),
    val forgottenFavorites: List<Song> = emptyList(),
)

/** "Similar to" an artist or a song played a lot. */
data class SimilarShelf(
    val title: String,
    val picture: String?,
    val round: Boolean,
    val items: List<YTItem>,
)

private const val TWO_WEEKS_MS = 14L * 86_400_000
private const val QUICK_PICKS = 20

/**
 * What the Home page shows. Nothing is fetched until [show] is first called; [refresh] fetches
 * everything again, and so does a change of account.
 */
class HomeController(
    private val api: OnlineApi,
    private val library: Library,
    /** Changes when someone else signs in, or the content language or country does; the first value is ignored. */
    reloadOn: Flow<Any?>? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val mutableFeed = MutableStateFlow(HomeFeed())
    val feed: StateFlow<HomeFeed> = mutableFeed.asStateFlow()

    private val mutableShelves = MutableStateFlow(HomeShelves())
    val shelves: StateFlow<HomeShelves> = mutableShelves.asStateFlow()

    private val mutableSimilar = MutableStateFlow<List<SimilarShelf>>(emptyList())
    val similar: StateFlow<List<SimilarShelf>> = mutableSimilar.asStateFlow()

    private val mutableAccountPlaylists = MutableStateFlow<List<PlaylistItem>>(emptyList())
    val accountPlaylists: StateFlow<List<PlaylistItem>> = mutableAccountPlaylists.asStateFlow()

    private var shown = false
    private var loading: Job? = null
    private var feedJob: Job? = null

    /** The feed without a chip, kept so that unpicking a chip shows it again at once. */
    private var unfiltered: HomeFeed? = null

    init {
        if (reloadOn != null) {
            scope.launch {
                reloadOn.distinctUntilChanged().drop(1).collect { if (shown) refresh() }
            }
        }
    }

    @Synchronized
    fun show() {
        if (shown) return
        shown = true
        refresh()
    }

    @Synchronized
    fun refresh() {
        shown = true
        loading?.cancel()
        feedJob?.cancel()
        unfiltered = null
        mutableFeed.update { it.copy(loading = true, failed = false, selected = null, loadingMore = false) }
        loading =
            scope.launch {
                launch { quietly("shelves") { mutableShelves.value = readShelves() } }
                launch { loadFeed(chip = null) }
                launch { quietly("account playlists") { mutableAccountPlaylists.value = api.accountPlaylists() } }
                launch { quietly("similar") { mutableSimilar.value = readSimilar() } }
            }
    }

    /** Picks a filter chip; picking the chosen one again removes the filter. */
    @Synchronized
    fun select(chip: HomePage.Chip) {
        val current = mutableFeed.value
        feedJob?.cancel()
        if (chip == current.selected) {
            val before = unfiltered
            if (before != null) {
                mutableFeed.value = before.copy(selected = null, loading = false, loadingMore = false)
            } else {
                mutableFeed.update { it.copy(loading = true, selected = null) }
                feedJob = scope.launch { loadFeed(chip = null) }
            }
            return
        }
        if (current.selected == null && !current.loading && !current.failed) unfiltered = current
        mutableFeed.update { it.copy(loading = true, failed = false, selected = chip, loadingMore = false) }
        feedJob = scope.launch { loadFeed(chip) }
    }

    /** The next rows of the feed, when the page is scrolled to its end. */
    @Synchronized
    fun loadMore() {
        val current = mutableFeed.value
        val continuation = current.continuation ?: return
        if (current.loading || current.loadingMore) return
        mutableFeed.update { it.copy(loadingMore = true) }
        feedJob =
            scope.launch {
                try {
                    val page = api.home(continuation = continuation)
                    val sections = filtered(page.sections, library.currentFilter())
                    mutableFeed.update {
                        if (it.continuation != continuation) {
                            it
                        } else {
                            it.copy(sections = it.sections + sections, continuation = page.continuation, loadingMore = false)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Could not load more of home: ${describe(e)}")
                    // Stop asking; "Refresh" starts over.
                    mutableFeed.update { it.copy(continuation = null, loadingMore = false) }
                }
            }
    }

    private suspend fun loadFeed(chip: HomePage.Chip?) {
        try {
            val page = api.home(params = chip?.endpoint?.params)
            val sections = filtered(page.sections, library.currentFilter())
            // A filtered page has no chips of its own that matter: keep the ones shown.
            mutableFeed.update { before ->
                HomeFeed(
                    loading = false,
                    chips =
                        if (chip == null) {
                            page.chips.orEmpty().filterNot { it.title.contains("podcast", ignoreCase = true) }
                        } else {
                            before.chips
                        },
                    selected = chip,
                    sections = sections,
                    continuation = page.continuation,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not load home: ${describe(e)}")
            mutableFeed.update { it.copy(loading = false, failed = true, sections = emptyList(), continuation = null) }
        }
    }

    private fun filtered(
        sections: List<HomePage.Section>,
        filter: ContentFilter,
    ): List<HomePage.Section> =
        sections.mapNotNull { section ->
            val items = filter.apply(section.items)
            if (items.isEmpty()) null else section.copy(items = items)
        }

    private suspend fun readShelves(): HomeShelves {
        val filter = library.currentFilter()
        val database = library.database
        val from = twoWeeksAgo()

        fun List<Song>.sample() = filter { filter.allows(it) }.distinctBy { it.id }.shuffled().take(QUICK_PICKS)

        // As Android: related songs of what was played, else what was played last.
        val quickPicks =
            database.quickPicks().first().sample().ifEmpty { database.recentSongs(60).first().sample() }

        val songs =
            database
                .mostPlayedSongs(from, limit = 15, offset = 5)
                .first()
                .filter { filter.allows(it) }
                .shuffled()
                .take(10)
        val albums =
            database
                .mostPlayedAlbums(from, limit = 8, offset = 2)
                .first()
                .filter { it.album.thumbnailUrl != null && it.artists.none { artist -> artist.blockedAt != null } }
                .shuffled()
                .take(5)
        val artists =
            database
                .mostPlayedArtists(from)
                .first()
                .filter { it.artist.blockedAt == null && it.artist.isYouTubeArtist && it.artist.thumbnailUrl != null }
                .shuffled()
                .take(5)

        val forgotten =
            database
                .forgottenFavorites()
                .first()
                .filter { filter.allows(it) }
                .shuffled()
                .take(20)

        return HomeShelves(quickPicks, (songs + albums + artists).shuffled(), forgotten)
    }

    /** Plays are saved as local time read as UTC (as on Android), so "two weeks ago" is too. */
    private fun twoWeeksAgo(): Long = LocalDateTime.now().toInstant(ZoneOffset.UTC).toEpochMilli() - TWO_WEEKS_MS

    private suspend fun readSimilar(): List<SimilarShelf> =
        coroutineScope {
            val filter = library.currentFilter()
            val database = library.database
            val from = twoWeeksAgo()

            val artists =
                database
                    .mostPlayedArtists(from, limit = 10)
                    .first()
                    .ifEmpty { database.mostPlayedArtists(0L, limit = 10).first() }
                    .filter { it.artist.blockedAt == null && it.artist.isYouTubeArtist }
                    .shuffled()
                    .take(3)
            val songs =
                database
                    .mostPlayedSongs(from, limit = 10)
                    .first()
                    .ifEmpty { database.mostPlayedSongs(0L, limit = 10).first() }
                    .filter { it.album != null && filter.allows(it) }
                    .shuffled()
                    .take(2)

            val fromArtists =
                artists.map { artist ->
                    async {
                        orNull("similar artists") {
                            // The last two rows of an artist's page: related playlists and artists.
                            val items = api.artist(artist.id).sections.takeLast(2).flatMap { it.items }
                            SimilarShelf(
                                artist.artist.name,
                                artist.artist.thumbnailUrl,
                                round = true,
                                items = filter.apply(items).distinctBy { it.id }.shuffled(),
                            )
                        }
                    }
                }
            val fromSongs =
                songs.map { song ->
                    async {
                        orNull("related songs") {
                            api.related(song.id)?.let { page ->
                                val items =
                                    page.songs.shuffled().take(8) + page.albums.shuffled().take(4) +
                                        page.artists.shuffled().take(4) + page.playlists.shuffled().take(4)
                                SimilarShelf(
                                    song.song.title,
                                    song.song.thumbnailUrl,
                                    round = false,
                                    items = filter.apply(items).distinctBy { it.id }.shuffled(),
                                )
                            }
                        }
                    }
                }
            (fromArtists + fromSongs).awaitAll().filterNotNull().filter { it.items.isNotEmpty() }.shuffled()
        }

    private suspend fun <T> orNull(
        what: String,
        block: suspend () -> T,
    ): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not read $what: ${describe(e)}")
            null
        }

    private suspend fun quietly(
        what: String,
        block: suspend () -> Unit,
    ) {
        orNull(what, block)
    }

    private fun describe(error: Throwable) = "${error.javaClass.simpleName}: ${error.message?.take(160)}"

    override fun close() = scope.cancel()

    private companion object {
        const val TAG = "home"
    }
}

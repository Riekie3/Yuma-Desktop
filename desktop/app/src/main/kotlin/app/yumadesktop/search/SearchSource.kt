/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.search

import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.innertube.SearchFilter
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.pages.SearchResult

enum class SearchTab { SONGS, ALBUMS, ARTISTS, PLAYLISTS }

/** Results so far, plus the tokens for the next page (empty when there is no more). */
data class ResultPage(
    val items: List<YTItem>,
    val next: List<String> = emptyList(),
)

/** Where search results come from. All functions throw when the request fails. */
interface SearchSource {
    suspend fun suggestions(query: String): List<String>

    suspend fun search(
        query: String,
        tab: SearchTab,
    ): ResultPage

    suspend fun more(next: List<String>): ResultPage
}

class YouTubeSearchSource(
    private val session: YouTubeSession,
) : SearchSource {
    override suspend fun suggestions(query: String): List<String> =
        onYouTube { YouTube.searchSuggestions(query).getOrThrow().queries }

    override suspend fun search(
        query: String,
        tab: SearchTab,
    ): ResultPage =
        onYouTube {
            // YouTube Music has two kinds of playlists; the Playlists tab shows both, official ones first.
            val filters =
                when (tab) {
                    SearchTab.SONGS -> listOf(SearchFilter.FILTER_SONG)
                    SearchTab.ALBUMS -> listOf(SearchFilter.FILTER_ALBUM)
                    SearchTab.ARTISTS -> listOf(SearchFilter.FILTER_ARTIST)
                    SearchTab.PLAYLISTS ->
                        listOf(SearchFilter.FILTER_FEATURED_PLAYLIST, SearchFilter.FILTER_COMMUNITY_PLAYLIST)
                }
            combine(filters.map { filter -> suspend { YouTube.search(query, filter) } })
        }

    override suspend fun more(next: List<String>): ResultPage =
        onYouTube { combine(next.map { token -> suspend { YouTube.searchContinuation(token) } }) }

    private suspend fun <T> onYouTube(block: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            session.prepare()
            block()
        }

    /** Runs the requests together. Fails only when every one of them fails. */
    private suspend fun combine(requests: List<suspend () -> Result<SearchResult>>): ResultPage =
        coroutineScope {
            val results = requests.map { request -> async { request() } }.awaitAll()
            results.forEach { result ->
                (result.exceptionOrNull() as? CancellationException)?.let { throw it }
            }
            val pages = results.mapNotNull { it.getOrNull() }
            if (pages.isEmpty()) results.firstOrNull()?.getOrThrow()
            ResultPage(
                items = pages.flatMap { it.items }.distinctBy { it.id },
                next = pages.filter { it.items.isNotEmpty() }.mapNotNull { it.continuation },
            )
        }
}

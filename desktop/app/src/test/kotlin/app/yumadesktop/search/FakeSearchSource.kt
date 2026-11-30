/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.search

import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.SongItem
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** Made-up results, no network. Each tab has [pageSize] items per page and [pages] pages. */
class FakeSearchSource(
    private val pageSize: Int = 10,
    private val pages: Int = 2,
    private val artistOf: (position: Int) -> Artist = { Artist("Test artist", null) },
) : SearchSource {
    @Volatile
    var offline = false

    /** Every request made, for assertions. */
    val calls = CopyOnWriteArrayList<String>()

    override suspend fun suggestions(query: String): List<String> {
        calls += "suggest $query"
        check()
        return listOf("$query one", "$query two")
    }

    override suspend fun search(
        query: String,
        tab: SearchTab,
    ): ResultPage {
        calls += "search $query ${tab.name}"
        check()
        return page(query, tab, 1)
    }

    override suspend fun more(next: List<String>): ResultPage {
        calls += "more ${next.single()}"
        check()
        val (query, tab, number) = next.single().split('|')
        return page(query, SearchTab.valueOf(tab), number.toInt())
    }

    private fun check() {
        if (offline) throw IOException("offline")
    }

    private fun page(
        query: String,
        tab: SearchTab,
        number: Int,
    ) = ResultPage(
        items =
            List(pageSize) { index ->
                val position = (number - 1) * pageSize + index + 1
                SongItem(
                    id = "$query-${tab.name}-$position",
                    title = "$query ${tab.name.lowercase()} $position",
                    artists = listOf(artistOf(position)),
                    duration = 200,
                    thumbnail = "",
                )
            },
        next = if (number < pages) listOf("$query|${tab.name}|${number + 1}") else emptyList(),
    )
}

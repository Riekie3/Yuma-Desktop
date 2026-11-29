/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.youtube

import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.VisitorDataKey
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.innertube.SearchFilter
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Talks to YouTube Music for real, signed out. Run with `gradlew :app:networkTest`. */
class InnerTubeNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun searchesAdeleSignedOut() =
        runBlocking {
            val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
            YouTubeSession(settings).prepare()
            assertNull("test must be signed out", YouTube.cookie)
            assertNotNull("visitor data", settings.get(VisitorDataKey))
            println("locale=${YouTube.locale}")

            val songs = YouTube.search("Adele", SearchFilter.FILTER_SONG).getOrThrow()
            val songItems = songs.items.filterIsInstance<SongItem>()
            println("songs=${songItems.size}: " + songItems.take(3).joinToString { "${it.title} (${it.duration}s)" })
            assertTrue("songs by Adele", songItems.any { song -> song.artists.any { it.name.contains("Adele", true) } })
            assertTrue("covers", songItems.all { !it.thumbnail.isNullOrBlank() })

            val more = YouTube.searchContinuation(requireNotNull(songs.continuation) { "no next page" }).getOrThrow()
            println("next page songs=${more.items.size}")
            assertFalse("next page", more.items.isEmpty())

            val albums = YouTube.search("Adele", SearchFilter.FILTER_ALBUM).getOrThrow()
            println("albums=${albums.items.size}: " + albums.items.take(3).joinToString { it.title })
            assertTrue("albums", albums.items.any { it is AlbumItem })

            val artists = YouTube.search("Adele", SearchFilter.FILTER_ARTIST).getOrThrow()
            println("artists=${artists.items.size}: " + artists.items.take(3).joinToString { it.title })
            assertTrue("artist Adele", artists.items.any { it is ArtistItem && it.title.equals("Adele", true) })

            for (filter in listOf(SearchFilter.FILTER_FEATURED_PLAYLIST, SearchFilter.FILTER_COMMUNITY_PLAYLIST)) {
                val playlists = YouTube.search("Adele", filter).getOrThrow()
                println("playlists=${playlists.items.size}: " + playlists.items.take(3).joinToString { it.title })
                assertTrue("playlists", playlists.items.any { it is PlaylistItem })
            }

            val suggestions = YouTube.searchSuggestions("Adel").getOrThrow()
            println("suggestions=${suggestions.queries}")
            assertTrue("suggestions", suggestions.queries.any { it.contains("adele", true) })
            settings.close()
        }
}

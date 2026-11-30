/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.library

import app.yumadesktop.player.Track
import app.yumadesktop.player.TrackArtist
import app.yumadesktop.settings.HideExplicitKey
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ContentFilterTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val blocked = ContentFilter(blockedArtistIds = setOf("UCbad"), blockedArtistNames = setOf("bad band"))

    private fun song(
        id: String,
        artist: Artist,
        explicit: Boolean = false,
    ) = SongItem(id = id, title = id, artists = listOf(artist), thumbnail = "", explicit = explicit)

    @Test
    fun aBlockedArtistsResultsAreLeftOutByIdOrName() {
        val items =
            listOf(
                song("byId", Artist("Renamed", "UCbad")),
                song("byName", Artist(" Bad Band ", null)),
                song("fine", Artist("Good", "UCgood")),
                ArtistItem(id = "UCbad", title = "Bad Band", thumbnail = null, shuffleEndpoint = null, radioEndpoint = null),
                ArtistItem(id = "UCgood", title = "Good", thumbnail = null, shuffleEndpoint = null, radioEndpoint = null),
                AlbumItem(
                    browseId = "album",
                    playlistId = "p",
                    title = "Album",
                    artists = listOf(Artist("Bad Band", "UCbad")),
                    thumbnail = "",
                ),
                PlaylistItem(
                    id = "playlist",
                    title = "Theirs",
                    author = Artist("Bad Band", "UCbad"),
                    songCountText = null,
                    thumbnail = null,
                    playEndpoint = null,
                    shuffleEndpoint = null,
                    radioEndpoint = null,
                ),
            )
        assertEquals(listOf("fine", "UCgood"), blocked.apply(items).map { it.id })
        assertEquals(items, ContentFilter().apply(items))
    }

    @Test
    fun explicitSongsAndVideosAreHiddenWhenAsked() {
        val items = listOf(song("rude", Artist("A", null), explicit = true), song("polite", Artist("A", null)))
        assertEquals(listOf("polite"), ContentFilter(hideExplicit = true).apply(items).map { it.id })

        val video = Track("v", "Video", "A", isVideo = true)
        assertFalse(ContentFilter(hideVideo = true).allows(video))
        assertTrue(ContentFilter(hideExplicit = true).allows(video))
    }

    @Test
    fun aTrackWithoutArtistDetailsIsMatchedByItsArtistText() {
        assertTrue(blocked.blocksArtistOf(Track("1", "One", "Bad Band")))
        assertTrue(blocked.blocksArtistOf(Track("2", "Two", "x", artistList = listOf(TrackArtist("UCbad", "x")))))
        assertFalse(blocked.blocksArtistOf(Track("3", "Three", "Good")))
    }

    @Test
    fun blockingUnblockingAndTheSettingsChangeTheFilter() =
        TestLibrary(temp.root).use { saved ->
            runBlocking {
                withTimeout(10_000) {
                    val library = saved.library
                    assertEquals(ContentFilter(), library.currentFilter())

                    library.artistBlocks.block("UCbad", "Bad Band").join()
                    saved.settings.set(HideExplicitKey, true)
                    val filter = library.contentFilter.filterNotNull().first { it.hideExplicit && it.blockedArtistIds.isNotEmpty() }
                    assertEquals(setOf("bad band"), filter.blockedArtistNames)

                    val artist = library.artistBlocks.blocked.first().single()
                    assertEquals("Bad Band", artist.name)
                    library.artistBlocks.unblock(artist).join()
                    library.contentFilter.filterNotNull().first { it.blockedArtistIds.isEmpty() }
                    assertEquals(emptyList<Any>(), library.artistBlocks.blocked.first())
                }
            }
        }
}

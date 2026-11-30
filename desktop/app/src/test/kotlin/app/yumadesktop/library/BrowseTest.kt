/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.library

import app.yumadesktop.data.constants.AlbumSortType
import app.yumadesktop.data.constants.ArtistSortType
import app.yumadesktop.data.constants.SongSortType
import app.yumadesktop.player.Track
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime

/** The library's lists against a real database (offline). */
class BrowseTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val browse get() = saved.library.browse

    @After
    fun tearDown() = saved.close()

    private fun like(vararg tracks: Track) =
        runBlocking {
            for (track in tracks) {
                saved.library.likes.toggle(track).join()
                // Saved dates are kept to the millisecond.
                Thread.sleep(3)
            }
        }

    private val banana = savedTrack("b", "Banana", artist = "Zed", albumId = "MPRE1")
    private val apple = savedTrack("a", "Apple", artist = "Amy", albumId = "MPRE2")
    private val cherry = savedTrack("c", "Cherry", artist = "Zed", albumId = "MPRE1")

    private fun titles(
        filter: SongFilter,
        type: SongSortType,
        descending: Boolean,
    ) = runBlocking { browse.songs(filter, type, descending).first().map { it.title } }

    @Test
    fun songsSortByDateNameAndArtistBothWays() {
        like(banana, apple, cherry)
        assertEquals(listOf("Banana", "Apple", "Cherry"), titles(SongFilter.LIKED, SongSortType.CREATE_DATE, false))
        assertEquals(listOf("Cherry", "Apple", "Banana"), titles(SongFilter.LIKED, SongSortType.CREATE_DATE, true))
        assertEquals(listOf("Apple", "Banana", "Cherry"), titles(SongFilter.LIKED, SongSortType.NAME, false))
        assertEquals(listOf("Cherry", "Banana", "Apple"), titles(SongFilter.LIKED, SongSortType.NAME, true))
        assertEquals("Apple", titles(SongFilter.LIKED, SongSortType.ARTIST, false).first())
    }

    @Test
    fun anUnlikedSongStaysInTheLibraryOnly() {
        like(banana, apple)
        like(banana)
        assertEquals(listOf("Apple"), titles(SongFilter.LIKED, SongSortType.NAME, false))
        assertEquals(listOf("Apple", "Banana"), titles(SongFilter.LIBRARY, SongSortType.NAME, false))
    }

    @Test
    fun albumsAndArtistsComeFromTheSavedSongs() {
        like(banana, apple, cherry)
        runBlocking {
            val byCount = browse.albums(AlbumSortType.SONG_COUNT, descending = true).first()
            assertEquals(listOf("MPRE1" to 2, "MPRE2" to 1), byCount.map { it.id to it.songCount })
            assertEquals("Album MPRE1", byCount.first().title)
            assertEquals(
                listOf("Album MPRE1", "Album MPRE2"),
                browse.albums(AlbumSortType.NAME, descending = false).first().map { it.title },
            )
            assertEquals(listOf("Banana", "Cherry"), browse.albumSongs("MPRE1").first().map { it.title })

            val artists = browse.artists(ArtistSortType.NAME, descending = false).first()
            assertEquals(listOf("Amy" to 1, "Zed" to 2), artists.map { it.artist.name to it.songCount })
            assertEquals(2, browse.artistSongs("UCZed").first().size)
        }
    }

    @Test
    fun aBlockedArtistsAlbumsAndNameAreLeftOut() {
        like(banana, apple, cherry)
        runBlocking {
            val zed = saved.database.getArtistById("UCZed")!!
            saved.database.upsert(zed.copy(blockedAt = LocalDateTime.now()))
            assertEquals(listOf("MPRE2"), browse.albums(AlbumSortType.NAME, descending = false).first().map { it.id })
            assertEquals(emptyList<String>(), browse.albumSongs("MPRE1").first().map { it.title })
            assertEquals(listOf("Amy"), browse.artists(ArtistSortType.NAME, descending = false).first().map { it.artist.name })
        }
    }
}

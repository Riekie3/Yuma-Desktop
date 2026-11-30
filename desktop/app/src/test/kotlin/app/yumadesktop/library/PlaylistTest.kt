/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.library

import app.yumadesktop.data.constants.PlaylistSortType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Playlists in a real database, across a restart. */
class PlaylistTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val songs = listOf("a", "b", "c", "d").map { savedTrack(it) }

    private suspend fun TestLibrary.titles(id: String) = library.playlists.songs(id).first().map { it.song.song.id }

    private suspend fun TestLibrary.positions(id: String) = library.playlists.songs(id).first().map { it.map.position }

    private suspend fun TestLibrary.onlyPlaylist() = library.playlists.all().first().single()

    @Test
    fun aPlaylistSurvivesARestartWithItsOrder() =
        runBlocking {
            TestLibrary(temp.root).use {
                it.library.playlists.create("  Road trip ", songs.take(2)).join()
                val id = it.onlyPlaylist().id
                it.library.playlists.add(id, songs[2]).join()
                it.library.playlists.add(id, songs[3]).join()
                it.library.playlists.add(id, songs[0]).join() // already there: not added twice
                assertEquals(listOf("a", "b", "c", "d"), it.titles(id))
                it.library.playlists.move(id, 3, 0).join()
                assertEquals(listOf("d", "a", "b", "c"), it.titles(id))
                it.library.playlists.move(id, 1, 2).join()
                assertEquals(listOf("d", "b", "a", "c"), it.titles(id))
            }
            TestLibrary(temp.root).use {
                val playlist = it.onlyPlaylist()
                assertEquals("Road trip", playlist.playlist.name)
                assertEquals(4, playlist.songCount)
                assertEquals(listOf("d", "b", "a", "c"), it.titles(playlist.id))
                assertEquals(listOf(0, 1, 2, 3), it.positions(playlist.id))
            }
        }

    @Test
    fun removingRenamingAndDeleting() =
        runBlocking {
            TestLibrary(temp.root).use {
                it.library.playlists.create("Mix", songs).join()
                val id = it.onlyPlaylist().id

                it.library.playlists.remove(it.library.playlists.songs(id).first()[1].map).join()
                assertEquals(listOf("a", "c", "d"), it.titles(id))
                assertEquals("no gaps", listOf(0, 1, 2), it.positions(id))
                it.library.playlists.add(id, songs[1]).join()
                assertEquals(listOf("a", "c", "d", "b"), it.titles(id))

                it.library.playlists.rename(id, "Evening").join()
                it.library.playlists.rename(id, "   ").join() // a blank name changes nothing
                assertEquals("Evening", it.onlyPlaylist().playlist.name)

                it.library.playlists.create("   ").join()
                assertEquals(1, it.library.playlists.all().first().size)

                it.library.playlists.delete(id).join()
                assertEquals(0, it.library.playlists.all().first().size)
                assertEquals("the songs stay", "Song a", it.database.getSongById("a")?.song?.title)
                assertEquals(emptyList<String>(), it.database.playlistSongIds(id))
            }
        }

    @Test
    fun listedByNameWhenAsked() =
        runBlocking {
            TestLibrary(temp.root).use {
                for (name in listOf("beta", "Alpha", "gamma")) it.library.playlists.create(name).join()
                suspend fun names(descending: Boolean) =
                    it.library.playlists.all(PlaylistSortType.NAME, descending).first().map { p -> p.playlist.name }
                assertEquals(listOf("Alpha", "beta", "gamma"), names(false))
                assertEquals(listOf("gamma", "beta", "Alpha"), names(true))
            }
        }
}

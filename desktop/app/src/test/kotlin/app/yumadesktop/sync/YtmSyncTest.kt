/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.sync

import app.yumadesktop.data.constants.AlbumSortType
import app.yumadesktop.data.constants.ArtistSortType
import app.yumadesktop.data.constants.SongSortType
import app.yumadesktop.library.SongFilter
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** The sync against a made-up account and a real database. */
class YtmSyncTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val database get() = saved.database
    private val browse get() = saved.library.browse
    private val api = FakeYtmApi()
    private val recordFile by lazy { File(temp.root, SyncRecordStore.FILE_NAME) }
    private val sync by lazy { YtmSync(database, api, SyncRecordStore(recordFile)) }

    @After
    fun tearDown() = saved.close()

    private fun fill() {
        api.liked = listOf(songItem("new"), songItem("old"))
        api.library = listOf(songItem("kept"))
        api.albums = listOf(albumItem("MPRE1"))
        api.albumSongs["MPRE1"] = listOf(songItem("track1"), songItem("track2"))
        api.artists = listOf(artistItem("UCfan"))
        api.playlists = listOf(playlistItem("LM"), playlistItem("PLmine"), playlistItem("PLtheirs", editable = false))
        api.contents["PLmine"] = listOf(songItem("two", "set2"), songItem("one", "set1"))
        api.contents["PLtheirs"] = listOf(songItem("three"))
    }

    private fun run(
        account: String = "account-a",
        selected: Set<String> = emptySet(),
    ) = runBlocking { sync.sync(SyncTarget(account, selected)) }

    private fun liked() = runBlocking { browse.songs(SongFilter.LIKED, SongSortType.CREATE_DATE, true).first().map { it.id } }

    private fun inLibrary() = runBlocking { browse.songs(SongFilter.LIBRARY, SongSortType.NAME, false).first().map { it.id } }

    private fun albums() = runBlocking { browse.albums(AlbumSortType.NAME, false).first().map { it.id to it.songCount } }

    private fun artists() = runBlocking { browse.artists(ArtistSortType.NAME, false).first().map { it.id } }

    private fun playlists() = runBlocking { saved.library.playlists.all().first().map { it.title } }

    private fun songsOf(browseId: String) =
        runBlocking {
            val id = database.playlistEntityByBrowseId(browseId)!!.id
            database.playlistSongs(id).first().map { it.song.id to it.map.setVideoId }
        }

    @Test
    fun theFirstSyncBringsEverything() {
        fill()
        val summary = run()

        assertEquals(emptySet<SyncPart>(), summary.failed)
        assertEquals(listOf(2, 1, 1, 1, 2), SyncPart.entries.map(summary::count))
        assertEquals(listOf("new", "old"), liked()) // newest like first, as the account lists them
        assertEquals(listOf("kept"), inLibrary())
        assertEquals(listOf("MPRE1" to 2), albums())
        assertEquals(listOf("track1", "track2"), runBlocking { browse.albumSongs("MPRE1").first().map { it.id } })
        assertTrue("UCfan" in artists()) // subscribed, though none of its songs are here
        assertEquals(listOf("Playlist PLmine", "Playlist PLtheirs"), playlists().sorted())
        assertEquals(listOf("two" to "set2", "one" to "set1"), songsOf("PLmine"))
        assertEquals(listOf("three" to null), songsOf("PLtheirs"))

        // Nothing changed: the same again.
        run()
        assertEquals(listOf("new", "old"), liked())
        assertEquals(listOf("two" to "set2", "one" to "set1"), songsOf("PLmine"))
        assertEquals(1, api.asked.count { it == "album:MPRE1" })
    }

    @Test
    fun onlyWhatASyncPutThereIsTakenAway() {
        // Liked here before ever syncing: also in the account, or not at all.
        runBlocking {
            saved.library.likes.toggle(savedTrack("mine", "Mine")).join()
            saved.library.likes.toggle(savedTrack("old", "Old")).join()
        }
        fill()
        run()
        assertEquals(setOf("new", "old", "mine"), liked().toSet())

        // The account loses everything but one liked song and one playlist.
        api.liked = listOf(songItem("new"))
        api.library = listOf(songItem("other"))
        api.albums = listOf(albumItem("MPRE2"))
        api.artists = listOf(artistItem("UCelse"))
        api.playlists = listOf(playlistItem("PLmine"))
        api.contents["PLmine"] = listOf(songItem("one", "set1"))
        run()

        // "old" was liked here first, so it stays although the account dropped it.
        assertEquals(setOf("new", "old", "mine"), liked().toSet())
        assertEquals(setOf("mine", "old", "other"), inLibrary().toSet())
        assertEquals(listOf("MPRE2"), albums().map { it.first })
        assertTrue("UCfan" !in artists() && "UCelse" in artists())
        assertEquals(listOf("Playlist PLmine"), playlists())
        assertEquals(listOf("one" to "set1"), songsOf("PLmine"))
    }

    @Test
    fun anotherAccountChangesTheLibraryAndBackAgain() {
        runBlocking { saved.library.likes.toggle(savedTrack("mine", "Mine")).join() }
        fill()
        run("account-a")

        // The second account has other likes and no playlists at all.
        val other = listOf(songItem("b1"))
        api.liked = other
        api.library = emptyList()
        api.albums = emptyList()
        api.artists = emptyList()
        api.playlists = emptyList()
        run("account-b")
        assertEquals(setOf("b1", "mine"), liked().toSet())
        assertEquals(listOf("mine"), inLibrary())
        assertEquals(emptyList<String>(), albums().map { it.first })
        assertTrue("UCfan" !in artists())
        assertEquals(emptyList<String>(), playlists())

        fill()
        run("account-a")
        assertEquals(setOf("new", "old", "mine"), liked().toSet())
        assertEquals(listOf("MPRE1"), albums().map { it.first })
        assertEquals(2, playlists().size)
    }

    @Test
    fun anEmptyOrFailedAnswerTakesNothingAway() {
        fill()
        run()

        api.liked = emptyList()
        api.failing += listOf("playlists", "albums")
        api.library = listOf(songItem("kept"))
        val summary = run()

        assertEquals(setOf(SyncPart.ALBUMS, SyncPart.PLAYLISTS), summary.failed)
        assertEquals(listOf("new", "old"), liked())
        assertEquals(listOf("MPRE1"), albums().map { it.first })
        assertEquals(2, playlists().size)

        // The record survived, so a real removal is still seen afterwards.
        api.failing.clear()
        api.liked = listOf(songItem("old"))
        run()
        assertEquals(listOf("old"), liked())
    }

    @Test
    fun songsComeOnlyForTheChosenPlaylists() {
        fill()
        val summary = run(selected = setOf("PLtheirs"))
        assertEquals(0, summary.skipped)
        assertEquals(2, playlists().size)
        assertEquals(emptyList<Pair<String, String?>>(), songsOf("PLmine"))
        assertEquals(listOf("three" to null), songsOf("PLtheirs"))
        assertTrue("playlist:PLmine" !in api.asked)

        api.failing += "playlist:PLmine"
        assertEquals(1, run().skipped)
    }

    @Test
    fun aPlaylistItsPageCallsEditableCanBeEdited() {
        // As YouTube does it: the list of playlists says nothing about editing your own one.
        api.playlists = listOf(playlistItem("PLown", editable = false), playlistItem("PLtheirs", editable = false))
        api.contents["PLown"] = listOf(songItem("one", "set1"))
        api.contents["PLtheirs"] = listOf(songItem("two", "set2"))
        api.editablePages += "PLown"
        run()

        fun editable() = runBlocking { saved.library.playlists.editable.first().map { it.title } }
        assertEquals(listOf("Playlist PLown"), editable())

        // Still so after a sync that doesn't read that playlist's page.
        run(selected = setOf("PLtheirs"))
        assertEquals(listOf("Playlist PLown"), editable())

        // The page no longer offers editing.
        api.editablePages.clear()
        run()
        assertEquals(emptyList<String>(), editable())
    }

    @Test
    fun nothingIsWrittenForAnAccountThatIsNoLongerInUse() {
        fill()
        try {
            runBlocking { sync.sync(SyncTarget("account-a", stillCurrent = { api.asked.isEmpty() })) }
            fail("kept syncing")
        } catch (expected: AccountChangedException) {
        }
        assertEquals(emptyList<String>(), liked())
        assertEquals(listOf("liked"), api.asked)
    }

    @Test
    fun aListIsReadToTheEndOrNotAtAll() =
        runBlocking {
            val pages = mapOf("2" to (listOf("c") to "3"), "3" to (listOf("d") to null))
            assertEquals(listOf("a", "b", "c", "d"), YouTubeMusicApi.allPages(listOf("a", "b"), "2") { pages.getValue(it) })
            val cut =
                runCatching {
                    YouTubeMusicApi.allPages(listOf("a"), "2") { if (it == "3") throw IOException("offline") else pages.getValue(it) }
                }
            assertTrue(cut.isFailure)
        }
}

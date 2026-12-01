/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.playlistcopy

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.player.Track
import app.yumadesktop.player.waitFor
import app.yumadesktop.spotify.SpotifySong
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Task 7.3: copying a Spotify playlist, with a made-up Spotify, a made-up YouTube Music and a
 * real database (runs offline, at once).
 */
class PlaylistCopyTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val database by lazy { MusicDatabase.open(File(temp.root, "db")) }

    @After
    fun tearDown() {
        database.close()
    }

    private fun spotify(
        id: String,
        title: String = "Song $id",
        artist: String = "Artist $id",
    ) = SpotifySong(id = id, title = title, artists = listOf(artist), durationMs = 200_000)

    private val playlist =
        listOf(spotify("s1"), spotify("s2"), spotify("s3"), spotify("s4"), spotify("s5"))
    private val source = PlaylistCopySource("pl1", "Road trip", "https://example.org/cover.jpg")

    /** What each song is searched for: found (the default), [NoMatch], or a search that fails (an exception). */
    private val outcomes = mutableMapOf<String, Any>()

    private object NoMatch

    private val searched = mutableListOf<String>()
    private val running = AtomicInteger()
    private val mostAtOnce = AtomicInteger()

    private fun found(spotifyId: String) = Track("yt-$spotifyId", "Song $spotifyId", "Artist $spotifyId", durationSeconds = 200)

    private suspend fun resolve(song: SpotifySong): Track? {
        val now = running.incrementAndGet()
        mostAtOnce.updateAndGet { maxOf(it, now) }
        try {
            delay(5)
            synchronized(searched) { searched += song.id }
            return when (val outcome = outcomes[song.id] ?: found(song.id)) {
                is Track -> outcome
                is Exception -> throw outcome
                else -> null
            }
        } finally {
            running.decrementAndGet()
        }
    }

    private class FakeYouTube(
        var addFails: Boolean = false,
    ) : YouTubePlaylists {
        val created = mutableListOf<String>()
        val added = mutableListOf<Pair<String, List<String>>>()
        val deleted = mutableListOf<String>()

        override suspend fun create(name: String): String {
            created += name
            return "PLremote${created.size}"
        }

        override suspend fun add(
            playlistId: String,
            songIds: List<String>,
        ): List<String?> {
            if (addFails) throw IOException("YouTube said no")
            added += playlistId to songIds
            return songIds.mapIndexed { index, _ -> "entry-${added.size}-$index" }
        }

        override suspend fun delete(playlistId: String) {
            deleted += playlistId
        }
    }

    private val youTube = FakeYouTube()

    private fun copier(songs: List<SpotifySong> = playlist) =
        PlaylistCopier(
            reader = { songs },
            resolve = ::resolve,
            writer = PlaylistCopyWriter(database, youTube),
        )

    private fun request(destination: PlaylistCopyDestination) = PlaylistCopyRequest(source, destination)

    private fun songIdsOf(playlistId: String) = runBlocking { database.playlistSongIds(playlistId) }

    @Test
    fun copiesToANewYouTubePlaylistInTheOrderOfTheOriginal() =
        runBlocking {
            val progress = java.util.Collections.synchronizedList(mutableListOf<PlaylistCopyProgress>())
            val outcome = copier().copy(request(PlaylistCopyDestination.NewYouTube("Road trip"))) { progress += it }

            val result = (outcome as PlaylistCopyState.Success).result
            assertEquals(5, result.added)
            assertEquals(5, result.total)
            assertTrue(result.failed.isEmpty())
            assertEquals(listOf("Road trip"), youTube.created)
            assertEquals(listOf("PLremote1" to listOf("yt-s1", "yt-s2", "yt-s3", "yt-s4", "yt-s5")), youTube.added)

            // Saved here too, with the account's playlist id and entry ids, so it can be edited.
            val saved = database.getPlaylistById(result.playlistId)!!
            assertEquals("Road trip", saved.playlist.name)
            assertEquals("PLremote1", saved.playlist.browseId)
            assertEquals("https://example.org/cover.jpg", saved.playlist.thumbnailUrl)
            assertEquals(listOf("yt-s1", "yt-s2", "yt-s3", "yt-s4", "yt-s5"), songIdsOf(result.playlistId))
            assertEquals(
                listOf("entry-1-0", "entry-1-1", "entry-1-2", "entry-1-3", "entry-1-4"),
                database.playlistSongMaps(result.playlistId, 0).map { it.setVideoId },
            )

            // Reading, then matching 1..5 of 5, then writing.
            assertEquals(PlaylistCopyStage.READING, progress.first().stage)
            val matching = progress.filter { it.stage == PlaylistCopyStage.MATCHING }
            assertEquals("in order", (1..5).toList(), matching.map { it.completed })
            assertTrue(matching.all { it.total == 5 })
            assertEquals(PlaylistCopyStage.WRITING, progress.last().stage)
        }

    @Test
    fun theMatchReportListsEverySongThatWasNotCopiedWithItsReason() =
        runBlocking {
            outcomes["s2"] = NoMatch
            outcomes["s4"] = IOException("offline")
            val outcome = copier().copy(request(PlaylistCopyDestination.NewYouTube("Road trip")))

            val result = (outcome as PlaylistCopyState.Success).result
            assertEquals(3, result.added)
            assertEquals(
                listOf(
                    CopyFailure("Song s2", "Artist s2", CopyFailureReason.NO_MATCH),
                    CopyFailure("Song s4", "Artist s4", CopyFailureReason.SEARCH_FAILED),
                ),
                result.failed,
            )
            assertEquals(listOf("yt-s1", "yt-s3", "yt-s5"), youTube.added.single().second)
        }

    @Test
    fun copiesToThisComputerOnlyWithoutTouchingTheAccount() =
        runBlocking {
            val outcome = copier().copy(request(PlaylistCopyDestination.NewLocal("Road trip (copy)")))
            val result = (outcome as PlaylistCopyState.Success).result
            val saved = database.getPlaylistById(result.playlistId)!!
            assertEquals("Road trip (copy)", saved.playlist.name)
            assertNull(saved.playlist.browseId)
            assertEquals(5, songIdsOf(result.playlistId).size)
            assertTrue(youTube.created.isEmpty() && youTube.added.isEmpty())
            // The songs are in the library now, so the playlist shows them.
            assertEquals("Song s1", database.getSongById("yt-s1")!!.song.title)
        }

    @Test
    fun nothingMatchedIsAFailureAndNothingIsMadeAnywhere() =
        runBlocking {
            for (song in playlist) outcomes[song.id] = NoMatch
            val outcome = copier().copy(request(PlaylistCopyDestination.NewYouTube("Road trip")))

            val failure = outcome as PlaylistCopyState.Failure
            assertEquals(5, failure.failed.size)
            assertTrue(youTube.created.isEmpty())
            assertTrue(database.playlists(app.yumadesktop.data.constants.PlaylistSortType.NAME, false).first().isEmpty())
        }

    @Test
    fun aPlaylistTheAccountRefusedToFillIsDeletedAgainAndNotSaved() =
        runBlocking {
            youTube.addFails = true
            val outcome = copier().copy(request(PlaylistCopyDestination.NewYouTube("Road trip")))

            assertTrue(outcome is PlaylistCopyState.Failure)
            assertEquals(listOf("PLremote1"), youTube.deleted)
            assertTrue(database.playlists(app.yumadesktop.data.constants.PlaylistSortType.NAME, false).first().isEmpty())
        }

    @Test
    fun aPlaylistThatCannotBeReadIsAFailure() =
        runBlocking {
            val broken =
                PlaylistCopier(
                    reader = { throw IOException("Spotify is not reachable") },
                    resolve = ::resolve,
                    writer = PlaylistCopyWriter(database, youTube),
                )
            val outcome = broken.copy(request(PlaylistCopyDestination.NewLocal("x")))
            assertTrue(outcome is PlaylistCopyState.Failure)
            assertTrue((outcome as PlaylistCopyState.Failure).failed.isEmpty())
        }

    @Test
    fun aSongListedTwiceGoesInOnce() =
        runBlocking {
            val twice = playlist + spotify("s1")
            val outcome = copier(twice).copy(request(PlaylistCopyDestination.NewLocal("x")))
            val result = (outcome as PlaylistCopyState.Success).result
            assertEquals(5, result.added)
            assertEquals(5, songIdsOf(result.playlistId).size)
        }

    @Test
    fun retryingAddsOnlyWhatWasMissing() =
        runBlocking {
            outcomes["s2"] = IOException("offline")
            val controller = PlaylistCopyController(copier())
            try {
                controller.start(request(PlaylistCopyDestination.NewYouTube("Road trip")))
                waitFor("the first copy") { controller.state.value is PlaylistCopyState.Success }
                val first = (controller.state.value as PlaylistCopyState.Success).result
                assertEquals(4, first.added)
                assertEquals(1, first.failed.size)

                // The search works now.
                outcomes.remove("s2")
                controller.retry()
                waitFor("the retry") { (controller.state.value as? PlaylistCopyState.Success)?.result?.failed?.isEmpty() == true }
                val second = (controller.state.value as PlaylistCopyState.Success).result
                assertEquals("the same playlist, not a second one", first.playlistId, second.playlistId)
                assertEquals(1, second.added)
                assertEquals(1, youTube.created.size)
                assertEquals(listOf("PLremote1" to listOf("yt-s1", "yt-s3", "yt-s4", "yt-s5"), "PLremote1" to listOf("yt-s2")), youTube.added)
                assertEquals(5, songIdsOf(second.playlistId).size)
                assertEquals(
                    "the new song comes after the others, with its entry id",
                    "yt-s2",
                    database.playlistSongMaps(second.playlistId, 0).last().songId,
                )
            } finally {
                controller.close()
            }
        }

    @Test
    fun onlyTwoSearchesRunAtOnce() =
        runBlocking {
            val outcome = copier(playlist + (6..12).map { spotify("s$it") }).copy(request(PlaylistCopyDestination.NewLocal("x")))
            assertTrue(outcome is PlaylistCopyState.Success)
            assertEquals(CopySearchesAtOnce, mostAtOnce.get())
        }

    @Test
    fun dismissingStopsTheCopyAndClearsTheReport() =
        runBlocking {
            val slow =
                PlaylistCopier(
                    reader = { playlist },
                    resolve = { song ->
                        delay(10_000)
                        found(song.id)
                    },
                    writer = PlaylistCopyWriter(database, youTube),
                )
            val controller = PlaylistCopyController(slow)
            try {
                controller.start(request(PlaylistCopyDestination.NewLocal("x")))
                waitFor("the copy to start") { controller.state.value is PlaylistCopyState.Running }
                controller.dismiss()
                assertEquals(PlaylistCopyState.Idle, controller.state.value)
                delay(100)
                assertEquals("a stopped copy says nothing more", PlaylistCopyState.Idle, controller.state.value)
                assertTrue(database.playlists(app.yumadesktop.data.constants.PlaylistSortType.NAME, false).first().isEmpty())
            } finally {
                controller.close()
            }
        }

    @Test
    fun tracksToAddLeavesOutWhatIsThereAndRepeats() {
        val a = Track("a", "A", "x")
        val b = Track("b", "B", "x")
        assertEquals(listOf(b), tracksToAdd(setOf("a"), listOf(a, b, b)))
    }
}

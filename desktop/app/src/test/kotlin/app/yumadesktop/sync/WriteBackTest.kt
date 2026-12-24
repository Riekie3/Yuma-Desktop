/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.sync

import app.yumadesktop.account.AccountStore
import app.yumadesktop.account.SignInMethod
import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.library.Library
import app.yumadesktop.library.savedTrack
import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.online.fakeAlbum
import app.yumadesktop.online.fakeArtist
import app.yumadesktop.online.fakeSong
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.youtube.AccountApi
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.innertube.models.AccountInfo
import re.muwmix.yuma.innertube.network.PlaybackAuthState
import re.muwmix.yuma.innertube.pages.AlbumPage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale

/** Likes and playlist changes sent to a made-up account (task 4.5). */
class WriteBackTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val settings by lazy { SettingsStore(File(temp.root, "s.preferences_pb")) }
    private val database by lazy { MusicDatabase.open(File(temp.root, "db")) }
    private val session by lazy {
        val account =
            object : AccountApi {
                override suspend fun dataSyncId() = Result.success("fake-channel")

                override suspend fun accountInfo() = Result.success(AccountInfo("Test Listener", null, null, null))
            }
        YouTubeSession(settings, Locale.US, AccountStore(File(temp.root, "accounts")), account) { Result.success("visitor") }
    }
    private val api = FakeYtmApi()
    private val record by lazy { SyncRecordStore(File(temp.root, SyncRecordStore.FILE_NAME)) }
    private val recent = RecentLikes()
    private val notices = Notices()
    private val writeBack by lazy { YtmWriteBack(session, database, api, record, recent, notices) }
    private val library by lazy { Library(database, settings, notices, writeBack = writeBack) }
    private val sync by lazy { YtmSync(database, api, record, recent) }

    @After
    fun tearDown() {
        library.close()
        writeBack.close()
        database.close()
        runBlocking { settings.close() }
        YouTube.authState = PlaybackAuthState()
    }

    private fun signedIn(block: suspend CoroutineScope.() -> Unit) =
        runBlocking<Unit> {
            session.signIn("SAPISID=fake; SID=fake", SignInMethod.PASTED_COOKIE)
            block()
        }

    private suspend fun accountId() = session.savedAccounts.first { it.isNotEmpty() }.single().id

    private fun edits() = synchronized(api.edits) { api.edits.toList() }

    private suspend fun waitFor(
        what: String,
        condition: suspend () -> Boolean,
    ) = withTimeout(10_000) {
        while (!condition()) delay(20)
    }.also { assertTrue(what, condition()) }

    private suspend fun likedIds() = database.likedSongIds().first()

    private suspend fun recorded() = record.read()[SyncPart.LIKED_SONGS].ids

    @Test
    fun aLikeAndItsRemovalAreSentAndNoted() =
        signedIn {
            library.likes.toggle(savedTrack("a")).join()
            waitFor("sent") { edits() == listOf("like a true") }
            waitFor("noted") { recorded() == setOf("a") }

            library.likes.toggle(savedTrack("a")).join()
            waitFor("removal sent") { edits().last() == "like a false" }
            waitFor("note gone") { recorded().isEmpty() }
        }

    @Test
    fun aDislikeIsSentAndCanBeTakenBack() =
        signedIn {
            library.likes.toggle(savedTrack("a")).join()
            waitFor("like sent") { recorded() == setOf("a") }

            library.dislikes.toggle(savedTrack("a")).join()
            waitFor("dislike sent") { edits().last() == "dislike a" }
            waitFor("no longer noted as liked") { recorded().isEmpty() }
            assertEquals(emptyList<String>(), likedIds())

            library.dislikes.toggle(savedTrack("a")).join()
            waitFor("rating taken away") { edits().last() == "like a false" }
        }

    @Test
    fun nothingIsSentSignedOutOrWithSyncOff() =
        runBlocking<Unit> {
            library.likes.toggle(savedTrack("a")).join()
            delay(300)
            assertEquals(emptyList<String>(), edits())

            session.signIn("SAPISID=fake; SID=fake", SignInMethod.PASTED_COOKIE)
            session.setSync(accountId(), false)
            library.likes.toggle(savedTrack("b")).join()
            delay(300)
            assertEquals(emptyList<String>(), edits())
        }

    @Test
    fun aLikeThatDoesNotArriveStaysHereAndSaysSo() =
        signedIn {
            api.failing += "like"
            val message = async(start = CoroutineStart.UNDISPATCHED) { notices.messages.first() }
            library.likes.toggle(savedTrack("a")).join()
            assertEquals(Notice.LikeNotSent, withTimeout(10_000) { message.await() })
            assertEquals(listOf("a"), likedIds())
            assertTrue(recorded().isEmpty())
        }

    @Test
    fun aSyncRightAfterLeavesFreshLikesAlone() =
        signedIn {
            val id = accountId()
            api.liked = listOf(songItem("old"))
            sync.sync(SyncTarget(id))

            // Liked "new" and unliked "old" here; YouTube still answers with the old list.
            library.likes.toggle(savedTrack("new")).join()
            library.likes.toggle(savedTrack("old")).join()
            waitFor("both sent") { edits().size == 2 }
            sync.sync(SyncTarget(id))
            assertEquals(listOf("new"), likedIds())
            assertEquals(setOf("new"), recorded())

            // Later the account no longer lists "new" (removed on the website): it goes here too.
            api.liked = listOf(songItem("other"))
            YtmSync(database, api, record, RecentLikes()).sync(SyncTarget(id))
            assertEquals(listOf("other"), likedIds())
        }

    private suspend fun syncedPlaylist(): String {
        api.playlists = listOf(playlistItem("PLroad"))
        api.contents["PLroad"] = listOf(songItem("one", "set1"))
        sync.sync(SyncTarget(accountId()))
        return database.playlistEntityByBrowseId("PLroad")!!.id
    }

    private suspend fun entries(playlistId: String) = database.playlistSongMaps(playlistId, 0).map { it.songId to it.setVideoId }

    @Test
    fun addingAndRemovingChangesTheSyncedPlaylistThereFirst() =
        signedIn {
            val id = syncedPlaylist()
            library.playlists.add(id, savedTrack("two")).join()
            assertEquals(listOf("add PLroad two"), edits())
            assertEquals(listOf("one" to "set1", "two" to "entry-two"), entries(id))

            library.playlists.remove(database.playlistSongMaps(id, 0).first()).join()
            assertEquals("remove PLroad one set1", edits().last())
            assertEquals(listOf("two" to "entry-two"), entries(id))
        }

    @Test
    fun aChangeYouTubeRefusesIsNotMadeHere() =
        signedIn {
            val id = syncedPlaylist()
            api.failing += listOf("add", "remove")
            val first = async(start = CoroutineStart.UNDISPATCHED) { notices.messages.first() }
            library.playlists.add(id, savedTrack("two")).join()
            assertEquals(Notice.PlaylistNotChanged("Playlist PLroad"), withTimeout(10_000) { first.await() })
            library.playlists.remove(database.playlistSongMaps(id, 0).first()).join()
            assertEquals(listOf("one" to "set1"), entries(id))
        }

    @Test
    fun anEntryWithoutItsIdIsLookedUpBeforeRemoving() =
        signedIn {
            val id = syncedPlaylist()
            val entry = database.playlistSongMaps(id, 0).single()
            database.update(entry.copy(setVideoId = null))
            library.playlists.remove(database.playlistSongMaps(id, 0).single()).join()
            assertEquals(listOf("remove PLroad one set1"), edits())
            assertEquals(emptyList<Pair<String, String?>>(), entries(id))
        }

    @Test
    fun playlistsMadeHereStayHere() =
        signedIn {
            library.playlists.create("Mine").join()
            val id = library.playlists.all().first().single().id
            library.playlists.add(id, savedTrack("a")).join()
            library.playlists.remove(database.playlistSongMaps(id, 0).single()).join()
            assertEquals(emptyList<String>(), edits())
            assertEquals(emptyList<Pair<String, String?>>(), entries(id))
        }

    @Test
    fun aSavedAlbumAndASubscriptionAreSent() =
        signedIn {
            val page = AlbumPage(fakeAlbum("x"), listOf(fakeSong("s1")), emptyList())
            library.bookmarks.toggleAlbum(page).join()
            waitFor("album saved") { edits() == listOf("list OLx true") }
            assertEquals(true, library.bookmarks.albumSaved("MPREx").first())
            library.bookmarks.toggleAlbum(page).join()
            waitFor("album removed") { edits().last() == "list OLx false" }

            val artist = fakeArtist("band")
            library.bookmarks.toggleArtist(artist).join()
            waitFor("subscribed") { edits().last() == "subscribe UCband true" }
            waitFor("noted") { record.read()[SyncPart.ARTISTS].ids == setOf("UCband") }
            assertEquals(true, library.bookmarks.artistSaved("UCband").first())
            library.bookmarks.toggleArtist(artist).join()
            waitFor("unsubscribed") { edits().last() == "subscribe UCband false" }
        }

    @Test
    fun aFailedSubscriptionStaysHereAndSaysSo() =
        signedIn {
            api.failing += "subscribe"
            val notice = async(start = CoroutineStart.UNDISPATCHED) { notices.messages.first() }
            library.bookmarks.toggleArtist(fakeArtist("band")).join()
            assertEquals(Notice.SaveNotSent, withTimeout(10_000) { notice.await() })
            assertEquals(true, library.bookmarks.artistSaved("UCband").first())
        }

    @Test
    fun renamingAndReorderingASyncedPlaylistAreSent() =
        signedIn {
            api.playlists = listOf(playlistItem("PLroad"))
            api.contents["PLroad"] = listOf(songItem("one", "set1"), songItem("two", "set2"), songItem("three", "set3"))
            sync.sync(SyncTarget(accountId()))
            val id = database.playlistEntityByBrowseId("PLroad")!!.id

            library.playlists.rename(id, "Long drive").join()
            assertEquals(listOf("rename PLroad Long drive"), edits())
            library.playlists.move(id, 0, 2).join()
            assertEquals("move PLroad set1 before null", edits().last())
            library.playlists.move(id, 2, 0).join()
            assertEquals("move PLroad set1 before set2", edits().last())

            api.failing += listOf("rename", "move")
            library.playlists.rename(id, "Not accepted").join()
            library.playlists.move(id, 0, 1).join()
            assertEquals("Long drive", database.getPlaylistById(id)!!.playlist.name)
            assertEquals(listOf("one", "two", "three"), entries(id).map { it.first })
        }

    @Test
    fun savingSomeoneElsesPlaylistIsSent() =
        signedIn {
            val id = library.playlists.saveOnline(playlistItem("PLtheirs").copy(isEditable = false), listOf(songItem("a", "s")))
            waitFor("saved") { edits() == listOf("list PLtheirs true") }
            assertEquals(listOf("a" to "s"), entries(id))
            library.playlists.removeSaved(database.getPlaylistById(id)!!.playlist).join()
            waitFor("removed") { edits().last() == "list PLtheirs false" }
            assertEquals(null, database.getPlaylistById(id))
        }
}

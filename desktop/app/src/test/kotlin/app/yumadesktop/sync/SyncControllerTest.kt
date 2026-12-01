/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.sync

import app.yumadesktop.account.AccountStore
import app.yumadesktop.account.SignInMethod
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.youtube.AccountApi
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AccountInfo
import moe.rukamori.archivetune.innertube.network.PlaybackAuthState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale

class SyncControllerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val api = FakeYtmApi().apply { liked = listOf(songItem("a")) }
    private val session by lazy {
        val account =
            object : AccountApi {
                override suspend fun dataSyncId() = Result.success("fake-channel")

                override suspend fun accountInfo() = Result.success(AccountInfo("Test Listener", null, null, null))
            }
        YouTubeSession(saved.settings, Locale.US, AccountStore(File(temp.root, "accounts")), account) { Result.success("visitor") }
    }
    private val controller by lazy {
        val store = SyncRecordStore(File(temp.root, SyncRecordStore.FILE_NAME))
        SyncController(session, YtmSync(saved.database, api, store), saved.database)
    }

    @After
    fun tearDown() {
        controller.close()
        saved.close()
        YouTube.authState = PlaybackAuthState()
    }

    private suspend fun done() =
        withTimeout(10_000) { controller.state.first { it is SyncController.State.Done } as SyncController.State.Done }

    @Test
    fun syncsTheAccountInUseUnlessSwitchedOff() =
        runBlocking<Unit> {
            // Signed out: nothing is asked for.
            controller.syncNow()
            withTimeout(10_000) { controller.state.first { it == SyncController.State.Idle } }
            Thread.sleep(200)
            assertTrue(api.asked.isEmpty())

            session.signIn("SAPISID=fake; SID=fake", SignInMethod.PASTED_COOKIE)
            controller.accountChanged()
            assertEquals(1, done().summary.count(SyncPart.LIKED_SONGS))

            val id = session.savedAccounts.value.single().id
            controller.setEnabled(id, false)
            withTimeout(10_000) { session.savedAccounts.first { !it.single().ytmSync } }
            withTimeout(10_000) { controller.state.first { it == SyncController.State.Idle } }
            val before = api.asked.size
            controller.syncNow()
            Thread.sleep(300)
            assertEquals(before, api.asked.size)

            // Switching it on syncs at once.
            controller.setEnabled(id, true)
            done()
            assertTrue(api.asked.size > before)
        }

    @Test
    fun theChosenPlaylistsAreSavedWithTheAccount() =
        runBlocking<Unit> {
            api.playlists = listOf(playlistItem("PLb"), playlistItem("PLa"))
            session.signIn("SAPISID=fake; SID=fake", SignInMethod.PASTED_COOKIE)
            controller.accountChanged()
            done()
            assertEquals(listOf("PLa", "PLb"), controller.playlists.first().map { it.browseId })

            val id = session.savedAccounts.value.single().id
            api.asked.clear()
            controller.choosePlaylists(id, setOf("PLb"))
            withTimeout(10_000) { session.savedAccounts.first { it.single().selectedPlaylists == setOf("PLb") } }
            withTimeout(10_000) { while ("playlist:PLb" !in synchronized(api.asked) { api.asked.toList() }) Thread.sleep(20) }
            done()
            assertTrue("playlist:PLa" !in api.asked)
        }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.online

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.account.AccountStore
import app.yumadesktop.account.SignInMethod
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.online.FakeOnlineApi
import app.yumadesktop.online.OnlinePages
import app.yumadesktop.online.fakeSong
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.QueueFiller
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.spotify.SpotifyAccountStore
import app.yumadesktop.spotify.SpotifyCookies
import app.yumadesktop.spotify.SpotifyMatcher
import app.yumadesktop.spotify.SpotifyPlaylistSummary
import app.yumadesktop.spotify.SpotifyProfileDetails
import app.yumadesktop.spotify.SpotifySession
import app.yumadesktop.spotify.SpotifySong
import app.yumadesktop.spotify.SpotifyToken
import app.yumadesktop.spotify.SpotifyTrackPage
import app.yumadesktop.spotify.SpotifyWeb
import app.yumadesktop.ui.items.Online
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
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
import java.util.concurrent.CopyOnWriteArrayList
import javax.imageio.ImageIO

/** Playlist pages with made-up YouTube Music and Spotify answers (offline). */
@OptIn(ExperimentalTestApi::class)
class PlaylistPagesUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val filler = QueueFiller(player)
    private val navigator = Navigator()
    private val api = FakeOnlineApi()
    private val pages = OnlinePages()
    private val searches = CopyOnWriteArrayList<String>()

    private val spotifyWeb =
        object : SpotifyWeb {
            override suspend fun token(
                spDc: String,
                spKey: String,
            ) = Result.success(SpotifyToken("token", Long.MAX_VALUE))

            override suspend fun profile(accessToken: String) = Result.success(SpotifyProfileDetails("Test Listener", null))

            override suspend fun playlists(accessToken: String) = Result.success(emptyList<SpotifyPlaylistSummary>())

            // Two pages of one entry each; "Unfindable" has no match.
            override suspend fun playlistTracks(
                accessToken: String,
                playlistId: String,
                offset: Int,
            ) = Result.success(
                SpotifyTrackPage(
                    listOf(
                        if (offset == 0) {
                            SpotifySong("sp1", "Morning Light", listOf("The Examples"), durationMs = 200_000)
                        } else {
                            SpotifySong("sp2", "Unfindable", listOf("Nobody"), durationMs = 100_000)
                        },
                    ),
                    total = 2,
                    read = 1,
                ),
            )
        }

    private val spotify by lazy { SpotifySession(SpotifyAccountStore(File(temp.root, "accounts")), spotifyWeb) }
    private val matcher by lazy {
        SpotifyMatcher(saved.database) { query ->
            searches += query
            listOf(fakeSong("yt-morning", "Morning Light", "The Examples"))
        }
    }

    @After
    fun tearDown() {
        filler.close()
        pages.close()
        player.close()
        saved.close()
    }

    private fun window(
        first: Screen,
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = 1200, height = 900) {
        navigator.navigate(first)
        setContent {
            AppContent(
                ThemeSettings(DarkMode.ON),
                navigator,
                player = player,
                library = saved.library,
                online = Online(api, pages, filler, spotify, matcher),
            )
        }
        block()
    }

    private fun ComposeUiTest.waitFor(tag: String) =
        waitUntil(tag, 5_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.count(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().size

    private fun ComposeUiTest.screenshot(name: String) {
        File("build/screenshots").mkdirs()
        waitForIdle()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/screenshots/$name.png"))
    }

    private fun queued() = player.queue.state.value.entries.map { it.track.id }

    private val everything = List(5) { "p$it" } + List(3) { "q$it" } + List(2) { "r$it" }

    @Test
    fun aLongPlaylistPlaysToItsEndAndCanBeSaved() {
        window(Screen.OnlinePlaylist("PLpublic", "Long list")) {
            waitFor("online-playlist-song")
            screenshot("playlist-online-fake")
            onNodeWithTag("online-play").performClick()
            waitUntil("all queued", 5_000) { queued() == everything }
            assertEquals("p0", engine.loads.first().id)
            assertTrue("suggestions are not part of the list", api.calls.none { it == "playlist more suggestions" })

            onNodeWithTag("online-save").performClick()
            waitUntil("saved", 5_000) { runBlocking { saved.library.playlists.savedCopy("PLpublic").first() != null } }
            val copy = runBlocking { saved.library.playlists.savedCopy("PLpublic").first()!! }
            assertEquals(everything, runBlocking { saved.library.playlists.songs(copy.id).first().map { it.song.id } })
            waitUntil("label", 5_000) { onAllNodesWithText("In library").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("online-save").performClick()
            waitUntil("removed", 5_000) { runBlocking { saved.library.playlists.savedCopy("PLpublic").first() == null } }
        }
    }

    @Test
    fun anOwnPlaylistOpensForEditingAndChanges() {
        window(Screen.OnlinePlaylist("PLmine", "My mix")) {
            waitFor("online-playlist-song")
            onNodeWithTag("online-edit").performClick()
            waitUntil("library page", 5_000) { navigator.current is Screen.Playlist }
            waitUntil("songs", 5_000) { count("playlist-song") == 3 }

            // Play from it, remove a song and rename it.
            onAllNodesWithTag("playlist-song").onFirst().performClick()
            waitUntil("playing", 5_000) { engine.loads.lastOrNull()?.id == "p0" }
            onAllNodesWithTag("playlist-song").onFirst().performMouseInput { rightClick() }
            onNodeWithText("Remove from playlist").performClick()
            waitUntil("removed", 5_000) { count("playlist-song") == 2 }
            onNodeWithTag("playlist-rename").performClick()
            waitFor("name-field")
            onNodeWithTag("name-field").performTextReplacement("Evening mix")
            onNodeWithTag("dialog-confirm").performClick()
            waitUntil("renamed", 5_000) {
                runBlocking { saved.library.playlists.savedCopy("PLmine").first()?.title == "Evening mix" }
            }
        }
    }

    @Test
    fun aSpotifyPlaylistPlaysWhatCanBeFound() {
        runBlocking { spotify.signIn(SpotifyCookies("fake-sp-dc-" + "x".repeat(40)), SignInMethod.PASTED_COOKIE) }
        window(Screen.SpotifyPlaylist("37i9", "Road trip")) {
            waitUntil("songs", 5_000) { count("spotify-song") == 2 }
            screenshot("playlist-spotify-fake")
            onNodeWithTag("spotify-play").performClick()
            waitUntil("matched", 5_000) { engine.loads.lastOrNull()?.id == "yt-morning" }
            waitUntil("the other was looked for", 5_000) { searches.any { it.contains("Unfindable") } }
            assertEquals(listOf("yt-morning"), queued())
        }
        // The match is remembered: no new search for it. (Searches for the other song may still arrive.)
        fun searchesForIt() = searches.count { it.contains("Morning Light") }
        val before = searchesForIt()
        val again = runBlocking { matcher.match(SpotifySong("sp1", "Morning Light", listOf("The Examples"), durationMs = 200_000)) }
        assertEquals("yt-morning", again?.id)
        assertEquals(before, searchesForIt())
        assertNull(runBlocking { matcher.match(SpotifySong("sp3", "Completely different", listOf("Someone"), durationMs = 10_000)) })
    }
}

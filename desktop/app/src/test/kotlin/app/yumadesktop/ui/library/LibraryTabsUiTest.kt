/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.account.SignInMethod
import app.yumadesktop.history.DatabaseHistoryStore
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.online.FakeOnlineApi
import app.yumadesktop.online.OnlinePages
import app.yumadesktop.online.fakeArtist
import app.yumadesktop.online.fakePlaylist
import app.yumadesktop.online.fakeSong
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.spotify.SpotifyAccountStore
import app.yumadesktop.spotify.SpotifyCookies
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO

/** Done check of task 5.8: every library tab and filter, with made-up accounts (offline). */
@OptIn(ExperimentalTestApi::class)
class LibraryTabsUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val navigator = Navigator()
    private val api = FakeOnlineApi()
    private val pages = OnlinePages()

    private val spotifyWeb =
        object : SpotifyWeb {
            override suspend fun token(
                spDc: String,
                spKey: String,
            ) = Result.success(SpotifyToken("token", Long.MAX_VALUE))

            override suspend fun profile(accessToken: String) = Result.success(SpotifyProfileDetails("Test Listener", null))

            override suspend fun playlists(accessToken: String) =
                Result.success(listOf(SpotifyPlaylistSummary("37i9", "Spotify road trip", "Someone", 12, null)))

            override suspend fun likedTracks(
                accessToken: String,
                offset: Int,
            ) = Result.success(
                SpotifyTrackPage(listOf(SpotifySong("l$offset", "Loved $offset", listOf("A Band"))), total = 2, read = 1),
            )
        }
    private val spotify by lazy { SpotifySession(SpotifyAccountStore(File(temp.root, "accounts")), spotifyWeb) }

    @After
    fun tearDown() {
        pages.close()
        player.close()
        saved.close()
    }

    private fun seed() =
        runBlocking {
            val library = saved.library
            library.likes.toggle(savedTrack("liked", "Liked song", "First Band", albumId = "MPREmine")).join()
            // Liked and unliked again: it stays in the library.
            val kept = savedTrack("kept", "Kept song", "Second Band", albumId = "MPREother")
            library.likes.toggle(kept).join()
            library.likes.toggle(kept).join()
            library.bookmarks.toggleAlbum(api.album("MPREsaved")).join()
            library.bookmarks.toggleArtist(fakeArtist("sub", "Subscribed Band")).join()
            library.playlists.create("Road", listOf(savedTrack("road", "Road song"))).join()
            library.playlists.saveOnline(fakePlaylist("PLcloud", "Cloud mix"), listOf(fakeSong("cloud")))
            val road = library.playlists.all().first().single { it.playlist.name == "Road" }
            library.tags.create("Chill", "#FF8A65", road.id).join()
            val history = DatabaseHistoryStore(saved.database)
            repeat(3) { history.add(savedTrack("often", "Played often"), 120_000) }
            history.add(savedTrack("once", "Played once"), 40_000)
        }

    private fun window(
        online: Online?,
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = 1200, height = 1000) {
        navigator.navigate(Screen.Library)
        setContent {
            AppContent(ThemeSettings(DarkMode.ON), navigator, player = player, library = saved.library, online = online)
        }
        block()
    }

    private fun ComposeUiTest.count(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().size

    private fun ComposeUiTest.waitFor(
        tag: String,
        number: Int = 1,
    ) = waitUntil("$number of $tag", 5_000) { count(tag) == number }

    private fun ComposeUiTest.shows(
        tag: String,
        text: String,
    ) = waitUntil("$tag $text", 5_000) {
        onAllNodes(hasTestTag(tag) and hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun ComposeUiTest.click(tag: String) {
        waitUntil(tag, 5_000) { count(tag) > 0 }
        onNodeWithTag(tag).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.screenshot(name: String) {
        File("build/screenshots").mkdirs()
        waitForIdle()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/screenshots/$name.png"))
    }

    @Test
    fun songsAlbumsAndArtistsWithTheirFilters() {
        seed()
        window(Online(api, pages)) {
            click("library-tab-songs")
            click("song-filter-liked")
            waitFor("library-song", 1)
            shows("library-song", "Liked song")
            click("song-filter-library")
            waitFor("library-song", 2)

            click("library-tab-albums")
            click("album-filter-library")
            // The albums of the two library songs, and the saved one.
            waitUntil("albums", 5_000) { count("album-row") >= 2 }
            shows("album-row", "Album MPREmine")
            click("album-filter-liked")
            waitFor("album-row", 1)
            shows("album-row", "Blue Hours")
            click("view-toggle")
            waitFor("album-list-grid")
            waitFor("album-row", 1)
            screenshot("library-albums-grid")
            click("view-toggle")
            waitUntil("rows again", 5_000) { count("album-list-grid") == 0 && count("album-list") == 1 }

            click("library-tab-artists")
            click("artist-filter-liked")
            waitFor("artist-row", 1)
            shows("artist-row", "Subscribed Band")
            click("artist-filter-library")
            shows("artist-row", "First Band")
            click("view-toggle")
            waitFor("artist-list-grid")
            click("view-toggle")
        }
    }

    @Test
    fun playlistsFromEveryPlaceAndTags() {
        seed()
        runBlocking { spotify.signIn(SpotifyCookies("fake-sp-dc-" + "x".repeat(40)), SignInMethod.PASTED_COOKIE) }
        window(Online(api, pages, spotify = spotify)) {
            click("library-tab-playlists")
            click("playlist-source-all")
            waitFor("auto-liked")
            waitFor("auto-top")
            waitFor("playlist-row", 2)
            waitFor("spotify-liked")
            waitFor("spotify-playlist-row", 1)
            screenshot("library-playlists")

            click("playlist-source-device")
            waitFor("playlist-row", 1)
            shows("playlist-row", "Road")
            waitFor("auto-liked", 0)
            waitFor("spotify-liked", 0)

            click("playlist-source-youtube")
            shows("playlist-row", "Cloud mix")
            waitFor("playlist-row", 1)

            click("playlist-source-spotify")
            waitFor("spotify-playlist-row", 1)
            waitFor("playlist-row", 0)
            waitFor("tag-filter", 0)

            // A chosen tag leaves only the playlists that have it.
            click("playlist-source-all")
            click("tag-filter")
            waitFor("playlist-row", 1)
            shows("playlist-row", "Road")
            waitFor("auto-liked", 0)
            click("tag-filter")
            waitFor("playlist-row", 2)
            click("tags-manage")
            waitFor("tag-row", 1)
            waitFor("tag-check", 0)
            click("dialog-cancel")

            click("view-toggle")
            waitFor("library-list-grid")
            waitFor("playlist-row", 2)
            screenshot("library-playlists-grid")
            click("view-toggle")

            // The lists the app makes.
            click("auto-liked")
            assertEquals("screen-title", "Liked songs", titleText())
            waitFor("library-song", 1)
            runOnIdle { navigator.back() }
            click("auto-top")
            waitUntil("played songs", 5_000) { count("library-song") == 2 }
            val order = onAllNodesWithTag("library-song").fetchSemanticsNodes().sortedBy { it.boundsInRoot.top }
            shows("library-song", "Played often")
            assertEquals("most played first", order.first().id, mostPlayedNode())
            click("top-period-week")
            waitFor("library-song", 2)
            screenshot("library-top")
            runOnIdle { navigator.back() }

            click("spotify-liked")
            waitFor("spotify-song", 2)
            onNodeWithText("Loved 0").assertExists()
        }
    }

    private fun ComposeUiTest.titleText(): String =
        onNodeWithTag("screen-title")
            .fetchSemanticsNode()
            .config
            .getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }
            .joinToString { it.text }

    private fun ComposeUiTest.mostPlayedNode(): Int =
        onNode(hasTestTag("library-song") and hasText("Played often")).fetchSemanticsNode().id

    @Test
    fun signedOutPlacesSayWhereToSignIn() {
        window(null) {
            click("library-tab-playlists")
            click("playlist-source-spotify")
            waitFor("sign-in-hint")
            click("playlist-source-youtube")
            waitFor("sign-in-hint")
            click("sign-in-settings")
            // The click is handled on the next frame: wait for the page, do not look at once.
            waitUntil("Settings opens", 5_000) { navigator.current == Screen.Settings }
            assertEquals(Screen.Settings, navigator.current)
            runOnIdle { navigator.back() }
            click("playlist-source-all")
            waitFor("auto-liked")
            waitUntil("nothing else", 5_000) { onAllNodesWithText("Spotify road trip").fetchSemanticsNodes().isEmpty() }
        }
    }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.account.AccountStore
import app.yumadesktop.account.BrowserRuntime
import app.yumadesktop.account.SignInController
import app.yumadesktop.account.SignInMethod
import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.player.Track
import app.yumadesktop.playlistcopy.PlaylistCopier
import app.yumadesktop.playlistcopy.PlaylistCopyController
import app.yumadesktop.playlistcopy.PlaylistCopyWriter
import app.yumadesktop.playlistcopy.YouTubePlaylists
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.spotify.SpotifyAccountStore
import app.yumadesktop.spotify.SpotifyCookies
import app.yumadesktop.spotify.SpotifyPlaylistSummary
import app.yumadesktop.spotify.SpotifyProfileDetails
import app.yumadesktop.spotify.SpotifySession
import app.yumadesktop.spotify.SpotifySong
import app.yumadesktop.spotify.SpotifyToken
import app.yumadesktop.spotify.SpotifyWeb
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale

/** Task 7.3: copying a Spotify playlist from Settings, with a made-up Spotify and YouTube Music. */
@OptIn(ExperimentalTestApi::class)
class PlaylistCopyUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private class FakeSpotify : SpotifyWeb {
        override suspend fun token(
            spDc: String,
            spKey: String,
        ) = Result.success(SpotifyToken("token", System.currentTimeMillis() + 3_600_000))

        override suspend fun profile(accessToken: String) = Result.success(SpotifyProfileDetails("Spotify Listener", null))

        override suspend fun playlists(accessToken: String) =
            Result.success(listOf(SpotifyPlaylistSummary("p1", "Road trip", "Spotify Listener", 3, null)))
    }

    private val settings by lazy { SettingsStore(File(temp.root, "s.preferences_pb")) }
    private val database by lazy { MusicDatabase.open(File(temp.root, "db")) }
    private val spotify by lazy { SpotifySession(SpotifyAccountStore(File(temp.root, "accounts")), FakeSpotify()) }
    private val youTube by lazy { YouTubeSession(settings, Locale.US, AccountStore(File(temp.root, "accounts"))) }
    private val signIn by lazy {
        val runtime = BrowserRuntime(File(temp.root, "kcef"), File(temp.root, "profile"), { OkHttpClient() })
        SignInController(youTube, runtime, spotify = spotify) { error("no browser in this test") }
    }

    private val songs =
        listOf(
            SpotifySong("s1", "First song", listOf("Band A")),
            SpotifySong("s2", "Lost song", listOf("Band B")),
            SpotifySong("s3", "Third song", listOf("Band C")),
        )

    private val copy by lazy {
        PlaylistCopyController(
            PlaylistCopier(
                reader = { songs },
                resolve = { song -> if (song.id == "s2") null else Track("yt-${song.id}", song.title, song.artists.joinToString()) },
                writer =
                    PlaylistCopyWriter(
                        database,
                        object : YouTubePlaylists {
                            override suspend fun create(name: String) = error("not signed in")

                            override suspend fun add(
                                playlistId: String,
                                songIds: List<String>,
                            ) = error("not signed in")

                            override suspend fun delete(playlistId: String) = Unit
                        },
                    ),
            ),
        )
    }

    @After
    fun tearDown() {
        copy.close()
        signIn.close()
        database.close()
        runBlocking { settings.close() }
    }

    private fun ComposeUiTest.waitForTag(tag: String) = waitUntil(tag, 10_000) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        val image = onAllNodes(isRoot()).onLast().captureToImage().asSkiaBitmap()
        val file = File("build/screenshots/$name.png").apply { parentFile.mkdirs() }
        file.writeBytes(Image.makeFromBitmap(image).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    @Test
    fun copyASpotifyPlaylistAndReadTheMatchReport() =
        runDesktopComposeUiTest(width = 1000, height = 900) {
            runBlocking { spotify.signIn(SpotifyCookies("fake-sp-dc-" + "x".repeat(40)), SignInMethod.PASTED_COOKIE) }
            val navigator = Navigator().apply { navigate(Screen.Settings) }
            setContent {
                AppContent(ThemeSettings(), navigator, settings = settings, youTube = youTube, signIn = signIn, playlistCopy = copy)
            }
            waitForTag("settings-page-integrations")
            onNodeWithTag("settings-page-integrations").performClick()
            waitForTag("spotify-playlists")
            onNodeWithTag("spotify-playlists").performScrollTo().performClick()
            waitForTag("spotify-playlist-copy")
            onAllNodesWithTag("spotify-playlist-copy").onFirst().performClick()

            // Signed out of YouTube Music: the account choice is explained and cannot be used.
            waitForTag("copy-needs-sign-in")
            shot("playlist-copy-choose")
            onNodeWithTag("copy-new-local").performClick()

            waitForTag("copy-done")
            onNodeWithTag("copy-done").assertTextContains("Copied 2 tracks")
            onNodeWithTag("copy-matched").assertTextContains("2 of 3 songs found on YouTube Music")
            onNodeWithTag("copy-missing").assertTextContains("1 track was not copied")
            onNodeWithTag("copy-failure").assertTextContains("Lost song - Band B: no match on YouTube Music")
            shot("playlist-copy-report")

            val made = runBlocking { database.playlists(app.yumadesktop.data.constants.PlaylistSortType.NAME, false).first() }
            assertEquals(listOf("Road trip"), made.map { it.playlist.name })
            assertEquals(listOf("yt-s1", "yt-s3"), runBlocking { database.playlistSongIds(made.single().id) })

            onNodeWithTag("copy-close").performClick()
            waitUntil("closed", 10_000) { onAllNodes(hasTestTag("copy-dialog")).fetchSemanticsNodes().isEmpty() }
            assertTrue(copy.state.value.toString(), copy.state.value.toString().contains("Idle"))
        }

    @Test
    fun theAccountChoiceIsOffWhileSignedOut() =
        runDesktopComposeUiTest(width = 1000, height = 900) {
            runBlocking { spotify.signIn(SpotifyCookies("fake-sp-dc-" + "x".repeat(40)), SignInMethod.PASTED_COOKIE) }
            val navigator = Navigator().apply { navigate(Screen.Settings) }
            setContent {
                AppContent(ThemeSettings(), navigator, settings = settings, youTube = youTube, signIn = signIn, playlistCopy = copy)
            }
            waitForTag("settings-page-integrations")
            onNodeWithTag("settings-page-integrations").performClick()
            waitForTag("spotify-playlists")
            onNodeWithTag("spotify-playlists").performScrollTo().performClick()
            waitForTag("spotify-playlist-copy")
            onAllNodesWithTag("spotify-playlist-copy").onFirst().performClick()
            waitForTag("copy-new-youtube")
            // Clicking it does nothing: no copy starts.
            onNodeWithTag("copy-new-youtube").performClick()
            waitForIdle()
            assertEquals("Idle", copy.state.value.toString().substringBefore('('))
            onNodeWithTag("copy-close").performClick()
        }
}

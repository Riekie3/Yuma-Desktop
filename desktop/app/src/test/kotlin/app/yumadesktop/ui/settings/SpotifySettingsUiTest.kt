/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.account.AccountStore
import app.yumadesktop.account.BrowserRuntime
import app.yumadesktop.account.SignInController
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.spotify.SpotifyAccountStore
import app.yumadesktop.spotify.SpotifyHttpException
import app.yumadesktop.spotify.SpotifyPlaylistSummary
import app.yumadesktop.spotify.SpotifyProfileDetails
import app.yumadesktop.spotify.SpotifySession
import app.yumadesktop.spotify.SpotifyToken
import app.yumadesktop.spotify.SpotifyWeb
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale

/** Task 4.6: the Spotify part of Settings, with a made-up Spotify. */
@OptIn(ExperimentalTestApi::class)
class SpotifySettingsUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val goodCookie = "fake-sp-dc-" + "x".repeat(40)

    /** Answers one made-up cookie; the playlists fail the first time when [failFirst]. */
    private class FakeSpotify(
        private val goodCookie: String,
        var failFirst: Boolean = false,
    ) : SpotifyWeb {
        override suspend fun token(
            spDc: String,
            spKey: String,
        ) = if (spDc == goodCookie) {
            Result.success(SpotifyToken("token", System.currentTimeMillis() + 3_600_000))
        } else {
            Result.failure(SpotifyHttpException(401, "Received anonymous token"))
        }

        override suspend fun profile(accessToken: String) = Result.success(SpotifyProfileDetails("Spotify Listener", null))

        override suspend fun playlists(accessToken: String): Result<List<SpotifyPlaylistSummary>> {
            if (failFirst) {
                failFirst = false
                return Result.failure(java.io.IOException("offline"))
            }
            return Result.success(
                listOf(
                    SpotifyPlaylistSummary("p1", "Road trip", "Spotify Listener", 12, null),
                    SpotifyPlaylistSummary("p2", "Focus", "Someone Else", 48, null),
                    SpotifyPlaylistSummary("p3", "Old favourites", null, null, null),
                ),
            )
        }
    }

    private val settings by lazy { SettingsStore(File(temp.root, "s.preferences_pb")) }
    private val web = FakeSpotify(goodCookie, failFirst = true)
    private val spotify by lazy { SpotifySession(SpotifyAccountStore(File(temp.root, "accounts")), web) }
    private val youTube by lazy { YouTubeSession(settings, Locale.US, AccountStore(File(temp.root, "accounts"))) }
    private val signIn by lazy {
        val runtime = BrowserRuntime(File(temp.root, "kcef"), File(temp.root, "profile"), { OkHttpClient() })
        SignInController(youTube, runtime, spotify = spotify) { error("no browser in this test") }
    }

    @After
    fun tearDown() {
        signIn.close()
        runBlocking { settings.close() }
    }

    private fun ComposeUiTest.openPage(page: String) {
        waitUntil(page, 10_000) { onAllNodes(hasTestTag("settings-page-$page")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("settings-page-$page").performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        val image = onAllNodes(isRoot()).onLast().captureToImage().asSkiaBitmap()
        val file = File("build/screenshots/$name.png").apply { parentFile.mkdirs() }
        file.writeBytes(Image.makeFromBitmap(image).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    private fun ComposeUiTest.waitForTag(tag: String) = waitUntil(tag, 10_000) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun pasteSpDcSeeTheNameAndThePlaylists() =
        runDesktopComposeUiTest(width = 1000, height = 900) {
            val navigator = Navigator().apply { navigate(Screen.Settings) }
            setContent { AppContent(ThemeSettings(), navigator, settings = settings, youTube = youTube, signIn = signIn) }
            openPage("integrations")
            waitForTag("spotify-sign-in")
            onNodeWithTag("spotify-sign-in").performScrollTo()
            shot("spotify-signed-out")

            // The browser download is asked about first, as for YouTube.
            onNodeWithTag("spotify-sign-in").performClick()
            waitForTag("dialog-cancel")
            onNodeWithTag("dialog-cancel").performClick()
            waitUntil("closed", 10_000) { signIn.state.value == SignInController.State.Idle }

            // Not a sign-in cookie.
            onNodeWithTag("spotify-paste-cookie").performScrollTo().performClick()
            waitForTag("account-cookie-field")
            onNodeWithTag("account-cookie-field").performTextInput("sp_t=abc")
            onNodeWithTag("dialog-confirm").performClick()
            waitForTag("account-problem")
            onNodeWithTag("account-problem").assertTextContains("not a Spotify sign-in cookie", substring = true)
            onNodeWithTag("dialog-confirm").performClick()

            // A cookie Spotify refuses.
            onNodeWithTag("spotify-paste-cookie").performScrollTo().performClick()
            waitForTag("account-cookie-field")
            onNodeWithTag("account-cookie-field").performTextInput("not-signed-in-" + "y".repeat(30))
            onNodeWithTag("dialog-confirm").performClick()
            waitForTag("account-problem")
            onNodeWithTag("account-problem").assertTextContains("Spotify did not accept", substring = true)
            onNodeWithTag("dialog-confirm").performClick()

            // The real thing; what was typed stays hidden.
            onNodeWithTag("spotify-paste-cookie").performScrollTo().performClick()
            waitForTag("account-cookie-field")
            onNodeWithTag("account-cookie-field").performTextInput("sp_dc=$goodCookie")
            val onScreen = onNodeWithTag("account-cookie-field").fetchSemanticsNode().config[SemanticsProperties.EditableText]
            assertFalse(onScreen.text.contains("sp_dc"))
            onNodeWithTag("dialog-confirm").performClick()
            waitForTag("spotify-name")
            onNodeWithTag("spotify-name").performScrollTo().assertTextEquals("Spotify Listener")
            shot("spotify-signed-in")

            // The list fails once (no internet), then loads with "Retry".
            onNodeWithTag("spotify-playlists").performScrollTo().performClick()
            waitForTag("spotify-playlists-failed")
            shot("spotify-playlists-failed")
            onNodeWithTag("spotify-playlists-retry").performClick()
            waitForTag("spotify-playlists-list")
            waitUntil("rows", 10_000) { onAllNodes(hasTestTag("spotify-playlist")).fetchSemanticsNodes().size == 3 }
            waitUntil("details", 10_000) { onAllNodes(hasText("by Someone Else  ·  48 songs")).fetchSemanticsNodes().isNotEmpty() }
            shot("spotify-playlists")
            onNodeWithTag("dialog-confirm").performClick()

            onNodeWithTag("spotify-sign-out").performScrollTo().performClick()
            waitForTag("dialog-confirm")
            onNodeWithTag("dialog-confirm").performClick()
            waitForTag("spotify-sign-in")
            assertFalse(File(temp.root, "accounts/${SpotifyAccountStore.FILE_NAME}").exists())
        }
}

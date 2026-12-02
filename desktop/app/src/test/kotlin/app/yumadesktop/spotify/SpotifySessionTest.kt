/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.spotify

import app.yumadesktop.account.BrowserRuntime
import app.yumadesktop.account.AccountStore
import app.yumadesktop.account.SignInController
import app.yumadesktop.account.SignInMethod
import app.yumadesktop.account.SignInProblem
import app.yumadesktop.account.SignInService
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.youtube.SignInException
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.Locale

/** Task 4.6 without the internet: a made-up Spotify that knows one made-up cookie. */
class SpotifySessionTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val goodCookie = "fake-sp-dc-" + "x".repeat(40)

    private class FakeSpotify(
        private val goodCookie: String,
    ) : SpotifyWeb {
        var now = 1_000_000L
        var tokensMade = 0
        var offline = false
        var refuseToken: String? = null
        val tokensUsed = mutableListOf<String>()

        override suspend fun token(
            spDc: String,
            spKey: String,
        ): Result<SpotifyToken> {
            if (offline) return Result.failure(IOException("offline"))
            if (spDc != goodCookie) return Result.failure(SpotifyHttpException(401, "Received anonymous token"))
            tokensMade++
            return Result.success(SpotifyToken("token-$tokensMade", now + 3_600_000))
        }

        override suspend fun profile(accessToken: String) = Result.success(SpotifyProfileDetails("Test Listener", "https://i.test/me.jpg"))

        override suspend fun playlists(accessToken: String): Result<List<SpotifyPlaylistSummary>> {
            tokensUsed += accessToken
            if (accessToken == refuseToken) return Result.failure(SpotifyHttpException(401, "token expired"))
            return Result.success(
                listOf(
                    SpotifyPlaylistSummary("p1", "Road trip", "Test Listener", 12, null),
                    SpotifyPlaylistSummary("p2", "Focus", null, null, null),
                ),
            )
        }
    }

    private fun store() = SpotifyAccountStore(File(temp.root, "accounts"))

    @Test
    fun signsInSavesEncryptedAndComesBackAfterARestartWithoutTheInternet() =
        runBlocking {
            val web = FakeSpotify(goodCookie)
            val session = SpotifySession(store(), web) { web.now }
            session.load()
            assertEquals(SpotifyState.SignedOut, session.state.value)

            val profile = session.signIn(SpotifyCookies(goodCookie, "fake-key"), SignInMethod.BROWSER)
            assertEquals("Test Listener", profile.name)
            assertEquals(SpotifyState.SignedIn(profile), session.state.value)

            val file = File(temp.root, "accounts/${SpotifyAccountStore.FILE_NAME}")
            val bytes = file.readBytes().decodeToString()
            assertTrue(bytes.startsWith("YUMA-SPOTIFY-1\n"))
            assertFalse("the cookie is not readable in the file", goodCookie in bytes || "fake-key" in bytes || "Test Listener" in bytes)

            web.offline = true
            val again = SpotifySession(store(), web) { web.now }
            again.load()
            assertEquals(SpotifyState.SignedIn(profile), again.state.value)
            val saved = store().load()!!
            assertEquals("fake-key", saved.spKey)
            assertFalse("toString hides the cookie", goodCookie in saved.toString())
        }

    @Test
    fun aCookieSpotifyRefusesOrNoInternetChangesNothing() =
        runBlocking {
            val web = FakeSpotify(goodCookie)
            val session = SpotifySession(store(), web) { web.now }
            val refused = runCatching { session.signIn(SpotifyCookies("not-signed-in-" + "y".repeat(30)), SignInMethod.PASTED_COOKIE) }
            assertEquals(SignInException.Reason.REFUSED, (refused.exceptionOrNull() as SignInException).reason)
            web.offline = true
            val offline = runCatching { session.signIn(SpotifyCookies(goodCookie), SignInMethod.PASTED_COOKIE) }
            assertEquals(SignInException.Reason.NETWORK, (offline.exceptionOrNull() as SignInException).reason)
            assertEquals(SpotifyState.SignedOut, session.state.value)
            assertNull(store().load())
        }

    @Test
    fun playlistsLoadWithTheTokenWhichIsRenewedWhenOldOrRefused() =
        runBlocking {
            val web = FakeSpotify(goodCookie)
            val session = SpotifySession(store(), web) { web.now }
            session.signIn(SpotifyCookies(goodCookie), SignInMethod.BROWSER)
            assertEquals(listOf("Road trip", "Focus"), session.playlists().getOrThrow().map { it.name })
            assertEquals(listOf("token-1"), web.tokensUsed)

            // Less than a minute left: a fresh one is fetched first.
            web.now += 3_600_000 - 30_000
            session.playlists().getOrThrow()
            assertEquals("token-2", web.tokensUsed.last())

            // Spotify refuses the token: renewed once, then the list loads.
            web.refuseToken = "token-2"
            session.playlists().getOrThrow()
            assertEquals(listOf("token-1", "token-2", "token-2", "token-3"), web.tokensUsed)

            // After a restart the token is not saved: a new one comes from the cookie.
            val again = SpotifySession(store(), web) { web.now }
            again.playlists().getOrThrow()
            assertEquals("token-4", web.tokensUsed.last())
        }

    @Test
    fun signingOutForgetsTheAccount() =
        runBlocking {
            val web = FakeSpotify(goodCookie)
            val session = SpotifySession(store(), web) { web.now }
            session.signIn(SpotifyCookies(goodCookie), SignInMethod.BROWSER)
            session.signOut()
            assertEquals(SpotifyState.SignedOut, session.state.value)
            assertFalse(File(temp.root, "accounts/${SpotifyAccountStore.FILE_NAME}").exists())
            assertTrue(session.playlists().isFailure)
        }

    @Test
    fun anUnreadableFileIsSetAsideAndCountsAsSignedOut() =
        runBlocking {
            val folder = File(temp.root, "accounts").apply { mkdirs() }
            File(folder, SpotifyAccountStore.FILE_NAME).writeText("YUMA-SPOTIFY-1\nnot encrypted")
            val session = SpotifySession(store(), FakeSpotify(goodCookie))
            session.load()
            assertEquals(SpotifyState.SignedOut, session.state.value)
            assertTrue(File(folder, "${SpotifyAccountStore.FILE_NAME}.unreadable").exists())
        }

    @Test
    fun pastedCookiesAreRead() {
        assertEquals(goodCookie, cleanPastedSpotifyCookie("  \"$goodCookie\" ")!!.spDc)
        val header = cleanPastedSpotifyCookie("Cookie: sp_t=abc; sp_dc=$goodCookie;\nsp_key=fake-key")!!
        assertEquals(goodCookie, header.spDc)
        assertEquals("fake-key", header.spKey)
        assertNull(cleanPastedSpotifyCookie("sp_t=abc; sp_key=fake-key"))
        assertNull(cleanPastedSpotifyCookie("short"))
        assertNull(cleanPastedSpotifyCookie("two words that are long enough"))
        assertNull(cleanPastedSpotifyCookie("   "))
    }

    @Test
    fun theSettingsStepsSignInToSpotifyWithAPastedCookie() =
        runBlocking {
            val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
            val youTube = YouTubeSession(settings, Locale.US, AccountStore(File(temp.root, "accounts")))
            val runtime = BrowserRuntime(File(temp.root, "kcef"), File(temp.root, "profile"), { OkHttpClient() })
            val web = FakeSpotify(goodCookie)
            val spotify = SpotifySession(store(), web) { web.now }
            val signIn = SignInController(youTube, runtime, spotify = spotify) { error("no browser in this test") }

            // The browser is not here yet: asked first, for Spotify.
            signIn.signInToSpotify()
            assertTrue(signIn.state.value is SignInController.State.ConfirmDownload)
            assertEquals(SignInService.SPOTIFY, signIn.service.value)
            signIn.cancel()

            signIn.signInToSpotifyWithCookie("sp_t=abc")
            assertEquals(SignInController.State.Failed(SignInProblem.NO_LOGIN_COOKIE), signIn.state.value)
            signIn.cancel()

            signIn.signInToSpotifyWithCookie("sp_dc=$goodCookie")
            // The controller is Idle before it starts too (after the cancel above), so Idle says
            // nothing: wait for the signed-in state itself.
            withTimeout(10_000) { spotify.state.first { it is SpotifyState.SignedIn } }
            withTimeout(10_000) { signIn.state.first { it == SignInController.State.Idle } }
            assertEquals("Test Listener", (spotify.state.value as SpotifyState.SignedIn).profile.name)
            assertEquals(SignInMethod.PASTED_COOKIE, (spotify.state.value as SpotifyState.SignedIn).profile.method)

            signIn.signOutOfSpotify()
            withTimeout(10_000) { spotify.state.first { it == SpotifyState.SignedOut } }
            signIn.close()
            settings.close()
        }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.spotify

import app.yumadesktop.account.SignInMethod
import app.yumadesktop.youtube.SignInException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Task 4.6 against the real Spotify (needs the internet; run with `:app:networkTest`): a made-up
 * cookie gets as far as Spotify's token service and is turned down as "not signed in".
 */
class SpotifyNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun aMadeUpCookieIsRefusedBySpotify() =
        runBlocking {
            SpotifyCoreWeb.install(temp.root)
            val session = SpotifySession(SpotifyAccountStore(temp.root))
            val result = runCatching { session.signIn(SpotifyCookies("made-up-" + "0".repeat(40)), SignInMethod.PASTED_COOKIE) }
            assertEquals(result.exceptionOrNull().toString(), SignInException.Reason.REFUSED, (result.exceptionOrNull() as SignInException).reason)
            assertEquals(SpotifyState.SignedOut, session.state.value)
        }
}

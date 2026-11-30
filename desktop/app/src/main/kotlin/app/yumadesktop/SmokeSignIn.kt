/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop

import app.yumadesktop.account.SignInController
import app.yumadesktop.account.SignInController.State
import app.yumadesktop.platform.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The `-Dyuma.smokeSignIn` check (task 4.1): opens the sign-in window the way "Sign in" does,
 * downloading the browser first if needed, keeps it open [seconds], then stops. Nobody signs
 * in; the log shows each step and the hosts of the pages that loaded.
 */
internal suspend fun smokeSignIn(
    signIn: SignInController,
    seconds: Long,
    openSettings: () -> Unit,
) {
    openSettings()
    val started = System.nanoTime()
    signIn.signInWithBrowser()
    if (signIn.state.value is State.ConfirmDownload) {
        Log.i("app", "Smoke sign-in: browser not installed, downloading")
        signIn.confirmDownload()
    }
    val reached =
        withTimeoutOrNull(15 * 60_000L) {
            signIn.state.first { it is State.InBrowser || it is State.Failed }
        }
    val ms = (System.nanoTime() - started) / 1_000_000
    Log.i("app", "Smoke sign-in: ${reached ?: "still ${signIn.state.value}"} after $ms ms")
    if (reached is State.InBrowser) delay(seconds * 1000)
    Log.i("app", "Smoke sign-in: closing (state ${signIn.state.value})")
    signIn.cancel()
}

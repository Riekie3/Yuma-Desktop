/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.account

import app.yumadesktop.platform.Log
import app.yumadesktop.spotify.SpotifySession
import app.yumadesktop.spotify.cleanPastedSpotifyCookie
import app.yumadesktop.youtube.AccountState
import app.yumadesktop.youtube.SignInException
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What went wrong, in words the Settings page turns into a message. */
enum class SignInProblem {
    NO_SPACE,
    DOWNLOAD_FAILED,
    BAD_DOWNLOAD,
    BROWSER_FAILED,
    RESTART_NEEDED,
    NO_LOGIN_COOKIE,
    NO_ACCOUNT_ID,
    REFUSED,
    NETWORK,
    SAVE_FAILED,
}

/** Which account a sign-in is for. */
enum class SignInService { YOUTUBE, SPOTIFY }

/**
 * Runs the sign-in steps the Settings page shows: asking before the browser download,
 * downloading, the sign-in window, and checking the account with YouTube. Also the
 * "paste cookie" way, switching between saved accounts, and signing out. The same steps sign in
 * to Spotify (task 4.6), one sign-in at a time.
 */
class SignInController(
    private val session: YouTubeSession,
    private val runtime: BrowserRuntime,
    /** Called after another account (or none) came into use: the library sync starts or stops. */
    private val onAccountChanged: () -> Unit = {},
    /** The Spotify account; null where a test leaves Spotify out. */
    val spotify: SpotifySession? = null,
    private val spotifyBrowserFactory: suspend (BrowserRuntime) -> SignInBrowser = { SignInBrowser.open(it, SPOTIFY_LOGIN_URL) },
    private val browserFactory: suspend (BrowserRuntime) -> SignInBrowser = { SignInBrowser.open(it) },
) {
    sealed interface State {
        data object Idle : State

        /** The browser isn't installed: ask first, showing the sizes. */
        data class ConfirmDownload(
            val downloadBytes: Long,
            val installedBytes: Long,
        ) : State

        data class Downloading(
            val doneBytes: Long,
            val totalBytes: Long,
        ) : State

        /** Checking and unpacking the download, or starting the browser. */
        data object Preparing : State

        /** The sign-in window is open. */
        data object InBrowser : State

        /** Asking YouTube which account it is. */
        data object Checking : State

        data class Failed(
            val problem: SignInProblem,
        ) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val mutableState = MutableStateFlow<State>(State.Idle)
    private val mutableBrowser = MutableStateFlow<SignInBrowser?>(null)
    private val mutableService = MutableStateFlow(SignInService.YOUTUBE)

    val state: StateFlow<State> = mutableState.asStateFlow()

    /** Which account the current (or last) sign-in is for: its section shows the progress. */
    val service: StateFlow<SignInService> = mutableService.asStateFlow()

    /** Whether the browser is downloaded (PoTokens are made in it, task 4.2). */
    val browserInstalled: Boolean
        get() = runtime.isInstalled

    /** The open sign-in browser, for the window that shows it. */
    val browser: StateFlow<SignInBrowser?> = mutableBrowser.asStateFlow()

    val isBusy: Boolean
        get() = state.value !is State.Idle && state.value !is State.Failed

    /** "Sign in": the browser, after asking to download it if it isn't here yet. */
    fun signInWithBrowser() = signInWithBrowser(SignInService.YOUTUBE)

    /** "Sign in to Spotify". */
    fun signInToSpotify() = signInWithBrowser(SignInService.SPOTIFY)

    private fun signInWithBrowser(service: SignInService) {
        if (isBusy) return
        if (service == SignInService.SPOTIFY && spotify == null) return
        mutableService.value = service
        if (runtime.isInstalled) {
            launch { openBrowser() }
        } else {
            mutableState.value = State.ConfirmDownload(runtime.pkg.downloadBytes, runtime.pkg.installedBytes)
        }
    }

    fun confirmDownload() {
        if (mutableState.value !is State.ConfirmDownload) return
        launch {
            mutableState.value = State.Downloading(0, runtime.pkg.downloadBytes)
            runtime.install(
                onDownload = { done, total -> mutableState.value = State.Downloading(done, total) },
                onUnpack = { mutableState.value = State.Preparing },
            )
            openBrowser()
        }
    }

    /** Signs in with a cookie the user pasted. */
    fun signInWithCookie(pasted: String) {
        if (isBusy) return
        mutableService.value = SignInService.YOUTUBE
        val cookie = cleanPastedCookie(pasted)
        if (cookie == null) {
            mutableState.value = State.Failed(SignInProblem.NO_LOGIN_COOKIE)
            return
        }
        launch {
            mutableState.value = State.Checking
            session.signIn(cookie, SignInMethod.PASTED_COOKIE)
            onAccountChanged()
        }
    }

    /** Signs in to Spotify with a pasted `sp_dc` value or cookie header. */
    fun signInToSpotifyWithCookie(pasted: String) {
        val spotify = spotify ?: return
        if (isBusy) return
        mutableService.value = SignInService.SPOTIFY
        val cookies = cleanPastedSpotifyCookie(pasted)
        if (cookies == null) {
            mutableState.value = State.Failed(SignInProblem.NO_LOGIN_COOKIE)
            return
        }
        launch {
            mutableState.value = State.Checking
            spotify.signIn(cookies, SignInMethod.PASTED_COOKIE)
        }
    }

    /** Forgets the Spotify account on this PC. */
    fun signOutOfSpotify() {
        val spotify = spotify ?: return
        scope.launch {
            runCatching {
                spotify.signOut()
                runtime.clearCookies()
            }.onFailure { Log.w(TAG, "Spotify sign-out did not finish", it) }
        }
    }

    /** Stops whatever is going on (download, sign-in window) and closes messages. */
    fun cancel() {
        job?.cancel()
        job = null
        if (mutableBrowser.value != null) {
            closeBrowser()
            // A half-finished Google sign-in stays in the browser otherwise.
            scope.launch { runCatching { runtime.clearCookies() } }
        }
        mutableState.value = State.Idle
    }

    /** Uses another saved account (task 4.3). */
    fun switchAccount(id: String) {
        if (isBusy) return
        launch {
            session.switchTo(id)
            onAccountChanged()
        }
    }

    /** Signs out of the account in use; other saved accounts stay. */
    fun signOut() {
        scope.launch {
            runCatching {
                session.signOut()
                onAccountChanged()
                runtime.clearCookies()
            }.onFailure { Log.w(TAG, "Sign-out did not finish", it) }
        }
    }

    /** Forgets a saved account on this PC. */
    fun removeAccount(id: String) {
        scope.launch {
            runCatching {
                val inUse = (session.accountState.value as? AccountState.SignedIn)?.id == id
                session.remove(id)
                if (inUse) onAccountChanged()
            }.onFailure { Log.w(TAG, "Account was not removed", it) }
        }
    }

    /** At app exit. */
    fun close() {
        scope.cancel()
        closeBrowser()
    }

    private suspend fun openBrowser() {
        mutableState.value = State.Preparing
        runtime.start()
        // "Add another account" must start on a blank sign-in page.
        runtime.clearCookies()
        val spotify = spotify
        if (mutableService.value == SignInService.SPOTIFY && spotify != null) {
            openSpotifyBrowser(spotify)
            return
        }
        val browser = browserFactory(runtime)
        mutableBrowser.value = browser
        mutableState.value = State.InBrowser
        try {
            val captured =
                try {
                    browser.awaitSignIn()
                } finally {
                    closeBrowser()
                }
            mutableState.value = State.Checking
            session.signIn(captured.cookie, SignInMethod.BROWSER, captured.visitorData, captured.dataSyncId)
            onAccountChanged()
        } finally {
            // The app keeps its own encrypted copy only; also when this failed or was stopped.
            withContext(NonCancellable) { runCatching { runtime.clearCookies() } }
        }
    }

    private suspend fun openSpotifyBrowser(spotify: SpotifySession) {
        val browser = spotifyBrowserFactory(runtime)
        mutableBrowser.value = browser
        mutableState.value = State.InBrowser
        try {
            val cookies =
                try {
                    browser.awaitSpotifySignIn()
                } finally {
                    closeBrowser()
                }
            mutableState.value = State.Checking
            spotify.signIn(cookies, SignInMethod.BROWSER)
        } finally {
            // The app keeps its own encrypted copy only; also when this failed or was stopped.
            withContext(NonCancellable) { runCatching { runtime.clearCookies() } }
        }
    }

    private fun closeBrowser() {
        val open = mutableBrowser.value ?: return
        mutableBrowser.value = null // the window goes first
        open.close()
    }

    private fun launch(block: suspend () -> Unit) {
        job?.cancel()
        job =
            scope.launch {
                try {
                    block()
                    mutableState.value = State.Idle
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    val problem = problemOf(error)
                    // Messages only: they never hold cookies.
                    Log.w(TAG, "Sign-in failed: $problem (${error.javaClass.simpleName}: ${error.message})")
                    mutableState.value = State.Failed(problem)
                }
            }
    }

    private fun problemOf(error: Throwable): SignInProblem =
        when (error) {
            is BrowserInstallException ->
                when (error.reason) {
                    BrowserInstallException.Reason.NO_SPACE -> SignInProblem.NO_SPACE
                    BrowserInstallException.Reason.NETWORK -> SignInProblem.DOWNLOAD_FAILED
                    BrowserInstallException.Reason.BAD_DOWNLOAD -> SignInProblem.BAD_DOWNLOAD
                    BrowserInstallException.Reason.START_FAILED -> SignInProblem.BROWSER_FAILED
                    BrowserInstallException.Reason.RESTART_NEEDED -> SignInProblem.RESTART_NEEDED
                }
            is SignInException ->
                when (error.reason) {
                    SignInException.Reason.NO_LOGIN_COOKIE -> SignInProblem.NO_LOGIN_COOKIE
                    SignInException.Reason.NO_ACCOUNT_ID -> SignInProblem.NO_ACCOUNT_ID
                    SignInException.Reason.REFUSED -> SignInProblem.REFUSED
                    SignInException.Reason.NETWORK -> SignInProblem.NETWORK
                    SignInException.Reason.SAVE_FAILED -> SignInProblem.SAVE_FAILED
                }
            is java.io.IOException -> SignInProblem.DOWNLOAD_FAILED
            else -> SignInProblem.BROWSER_FAILED
        }

    private companion object {
        const val TAG = "account"
    }
}

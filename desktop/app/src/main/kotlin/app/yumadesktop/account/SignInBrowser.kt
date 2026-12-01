/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/login/LoginScreen.kt
 * @ 525b6cf (polling the cookies while signing in, reading VISITOR_DATA and DATASYNC_ID from
 * the page), for Chromium (KCEF) instead of Android's WebView.
 */
package app.yumadesktop.account

import app.yumadesktop.platform.Log
import app.yumadesktop.spotify.SpotifyCookies
import app.yumadesktop.spotify.spotifyCookieMap
import dev.datlag.kcef.KCEFBrowser
import dev.datlag.kcef.KCEFClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.browser.CefRendering
import org.cef.handler.CefLoadHandlerAdapter
import java.awt.Component
import java.net.URI

/** What the sign-in page left behind. [toString] never shows the cookie. */
class CapturedSignIn(
    val cookie: String,
    val visitorData: String?,
    val dataSyncId: String?,
) {
    override fun toString() = "CapturedSignIn(cookie=<hidden>)"
}

/**
 * Google's sign-in page in Chromium. [awaitSignIn] returns once the YouTube sign-in cookie
 * appears, which happens when Google sends the page back to YouTube Music.
 */
class SignInBrowser private constructor(
    private val runtime: BrowserRuntime,
    private val client: KCEFClient,
) {
    private val pageLoaded = Channel<Unit>(Channel.CONFLATED)
    private lateinit var browser: KCEFBrowser

    @Volatile
    private var closed = false

    /** What the window shows. */
    val component: Component
        get() = browser.uiComponent

    suspend fun awaitSignIn(): CapturedSignIn {
        var waitedForPage = 0
        while (true) {
            withTimeoutOrNull(POLL_MS) { pageLoaded.receive() }
            if (closed) error("The sign-in window was closed")
            val url = browser.url
            val cookie = runtime.youTubeCookie(url) ?: continue
            if (!hasYouTubeLoginCookie(cookie)) continue
            // The cookie is set on the way back to YouTube Music; give the page a moment to
            // arrive, as it can say which account and visitor it is.
            val onYouTube = youTubeCookieOrigin(url) != null && !browser.isLoading
            if (!onYouTube && waitedForPage++ < PAGE_WAIT_POLLS) continue
            Log.i(TAG, "Sign-in cookie found")
            val fresh = runtime.youTubeCookie(browser.url) ?: cookie
            val html = if (onYouTube) pageSource() else null
            val visitorData = html?.let { pageSetting(it, "VISITOR_DATA") }
            val dataSyncId = html?.let { pageSetting(it, "DATASYNC_ID") }
            // Names and whether things were found, never the values.
            Log.i(TAG, "Cookie names: ${cookieNames(fresh)}")
            Log.i(TAG, "Page hints: visitor data ${found(visitorData)}, account id ${found(dataSyncId)}")
            return CapturedSignIn(fresh, visitorData, dataSyncId)
        }
    }

    /**
     * Waits for Spotify's sign-in cookie `sp_dc`, which Spotify sets when its sign-in page sends
     * the browser on to the web player (Android's SpotifyLoginSheet does the same with WebView).
     * `sp_key` is taken too when it is there.
     */
    suspend fun awaitSpotifySignIn(): SpotifyCookies {
        var waitedForPage = 0
        while (true) {
            withTimeoutOrNull(POLL_MS) { pageLoaded.receive() }
            if (closed) error("The sign-in window was closed")
            val header = runtime.cookiesAt(SPOTIFY_COOKIE_URL) ?: continue
            val cookies = spotifyCookieMap(header)
            val spDc = cookies["sp_dc"]?.takeIf { it.isNotBlank() } ?: continue
            // sp_key can come a moment later, on the web player's own page.
            if (cookies["sp_key"].isNullOrBlank() && browser.isLoading && waitedForPage++ < PAGE_WAIT_POLLS) continue
            Log.i(TAG, "Spotify sign-in cookie found; cookie names: ${cookieNames(header)}")
            return SpotifyCookies(spDc, cookies["sp_key"].orEmpty())
        }
    }

    private fun found(value: String?) = if (value != null) "found" else "not found"

    fun close() {
        if (closed) return
        closed = true
        pageLoaded.trySend(Unit)
        runCatching {
            browser.close(true)
            client.dispose()
        }.onFailure { Log.w(TAG, "Sign-in browser did not close cleanly", it) }
    }

    /**
     * The page's HTML, or null. (KCEF's way of running a script on the page never answered
     * here, so the settings are read from the HTML, as Android's last fallback does.)
     */
    private suspend fun pageSource(): String? {
        val answer = CompletableDeferred<String?>()
        runCatching { browser.getSource { html -> answer.complete(html) } }.onFailure { return null }
        return withTimeoutOrNull(SOURCE_TIMEOUT_MS) { answer.await() }
    }

    private fun listen() {
        client.addLoadHandler(
            object : CefLoadHandlerAdapter() {
                override fun onLoadEnd(
                    browser: CefBrowser?,
                    frame: CefFrame?,
                    httpStatusCode: Int,
                ) {
                    if (frame?.isMain != true) return
                    // The host only: addresses on the way can hold one-time codes.
                    val host = runCatching { URI(frame.url).host }.getOrNull()
                    Log.i(TAG, "Sign-in page loaded: $host ($httpStatusCode)")
                    pageLoaded.trySend(Unit)
                }
            },
        )
    }

    companion object {
        private const val TAG = "browser"
        private const val POLL_MS = 1_000L
        private const val PAGE_WAIT_POLLS = 10
        private const val SOURCE_TIMEOUT_MS = 3_000L

        private const val SPOTIFY_COOKIE_URL = "https://open.spotify.com/"

        /** Opens [startUrl]: Google's sign-in for YouTube Music, or Spotify's ([SPOTIFY_LOGIN_URL]). */
        suspend fun open(
            runtime: BrowserRuntime,
            startUrl: String = YOUTUBE_LOGIN_URL,
        ): SignInBrowser {
            val signIn = SignInBrowser(runtime, runtime.newClient())
            signIn.listen()
            signIn.browser = signIn.client.createBrowser(startUrl, CefRendering.DEFAULT, false)
            return signIn
        }
    }
}

/**
 * A value from the page's `ytcfg` settings in its HTML, e.g. `"DATASYNC_ID":"..."`
 * (Android's last fallback, LoginScreen.kt). Null when missing or empty.
 */
internal fun pageSetting(
    html: String,
    name: String,
): String? =
    Regex("""["']${Regex.escape(name)}["']\s*:\s*["']([^"']*)["']""")
        .find(html)
        ?.groupValues
        ?.get(1)
        ?.trim()
        ?.takeIf { it.isNotEmpty() && it != "||" && it != "null" }

/** The cookie names in a cookie header, for the log (never the values). */
internal fun cookieNames(cookie: String): String =
    cookie
        .split(';')
        .map { it.substringBefore('=').trim() }
        .filter { it.isNotEmpty() }
        .sorted()
        .joinToString(", ")

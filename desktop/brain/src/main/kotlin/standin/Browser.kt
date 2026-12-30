/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// Rebuilt from account/BrowserRuntime.kt and account/SignInBrowser.kt. The browser itself is the
// window's (WebView2, rust/crates/yd-app/src/browser.rs); here is what decides when someone is
// signed in. A change of those rules in the two files has to be made here too.
package app.yumadesktop.account

import app.yumadesktop.network.ProxyConfig
import app.yumadesktop.platform.Log
import app.yumadesktop.spotify.SpotifyCookies
import app.yumadesktop.spotify.spotifyCookieMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import okhttp3.OkHttpClient
import re.muwmix.yuma.innertube.utils.hasYouTubeLoginCookie
import java.io.File
import java.net.Proxy

private const val TAG = "browser"
private const val ANSWER_MS = 10_000L
private const val POLL_MS = 1_000L
private const val PAGE_WAIT_POLLS = 10
private const val SOURCE_TIMEOUT_MS = 3_000L
private const val SPOTIFY_COOKIE_URL = "https://open.spotify.com/"

/**
 * The way to the window's browser. Every question is a "need"; the answers can hold cookies, so
 * nothing of them is ever logged.
 */
class BrowserWindows(
    /** WebView2 is on this PC. */
    val available: Boolean,
    private val need: suspend (kind: String, value: JsonObject) -> JsonElement,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    /** Asks and waits; null when the window did not answer in time. */
    suspend fun ask(
        kind: String,
        value: JsonObject,
        waitMs: Long = ANSWER_MS,
    ): JsonObject? = withTimeoutOrNull(waitMs) { need(kind, value) as? JsonObject }

    /** Asks without a limit: for what a page says, whenever it says it. */
    suspend fun await(
        kind: String,
        value: JsonObject,
    ): JsonObject? = need(kind, value) as? JsonObject

    /** Says it without waiting for the answer. The message is on its way when this returns. */
    fun tell(
        kind: String,
        value: JsonObject,
    ) {
        scope.launch { runCatching { withTimeoutOrNull(ANSWER_MS) { need(kind, value) } } }
    }
}

internal fun step(
    name: String,
    more: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {},
): JsonObject =
    buildJsonObject {
        put("step", name)
        more()
    }

internal fun JsonObject.flag(name: String): Boolean = (get(name) as? JsonPrimitive)?.booleanOrNull == true

internal fun JsonObject.text(name: String): String? = (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

/** The stand-ins for the download: WebView2 is part of Windows, so there is nothing to fetch. */
data class BrowserPackage(
    val url: String,
    val downloadBytes: Long,
    val sha512: String,
    val installedBytes: Long,
)

class BrowserInstallException(
    val reason: Reason,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    enum class Reason { NO_SPACE, NETWORK, BAD_DOWNLOAD, START_FAILED, RESTART_NEEDED }
}

/** The names the linked logic knows the browser by. The folders are those of the old browser: not used. */
class BrowserRuntime(
    installDir: File,
    profileDir: File,
    http: () -> OkHttpClient,
    private val windows: BrowserWindows? = null,
    /** The proxy of the app's settings, for the next window. */
    internal val proxy: () -> ProxyConfig? = { null },
) {
    val pkg = BrowserPackage("", 0, "", 0)
    val isInstalled: Boolean get() = windows?.available == true

    suspend fun install(
        onDownload: (Long, Long) -> Unit,
        onUnpack: () -> Unit,
    ) = Unit

    suspend fun start() = Unit

    /** What a token page is opened through. */
    suspend fun newClient(): BrowserWindows =
        windows?.takeIf { it.available }
            ?: throw BrowserInstallException(BrowserInstallException.Reason.START_FAILED, "WebView2 is not on this PC")

    /** Every cookie the YouTube addresses get, as one header; null if none. */
    suspend fun youTubeCookie(currentUrl: String?): String? = mergeYouTubeCookies(headers(youTubeCookieUrls(currentUrl)))

    /** Every cookie [url] gets, as one header; null if none. */
    suspend fun cookiesAt(url: String): String? = headers(listOf(url)).first()

    private suspend fun headers(urls: List<String>): List<String?> {
        val answer = windows?.ask("signin", step("cookies") { putJsonArray("urls") { urls.forEach { add(it) } } })
        val headers = answer?.get("cookies") as? JsonArray
        return urls.indices.map { (headers?.getOrNull(it) as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotEmpty) }
    }

    /** Forgets every cookie of the sign-in browser: its data folder is removed. */
    suspend fun clearCookies() {
        windows?.takeIf { it.available }?.ask("signin", step("clear"))
    }

    /** A folder left by a run that ended badly; nothing in it is needed. */
    suspend fun removeLeftovers() = clearCookies()

    /** At app exit the window ends its browsers itself. */
    fun close() = Unit
}

/** What the sign-in page left behind. [toString] never shows the cookie. */
class CapturedSignIn(
    val cookie: String,
    val visitorData: String?,
    val dataSyncId: String?,
) {
    override fun toString() = "CapturedSignIn(cookie=<hidden>)"
}

/** Where the sign-in page is: `scheme://host` only, never the rest of the address. */
private class Page(
    val origin: String?,
    val loading: Boolean,
)

/**
 * Google's (or Spotify's) sign-in page in a WebView2 window. [awaitSignIn] returns once the
 * YouTube sign-in cookie appears, which happens when Google sends the page back to YouTube Music.
 */
class SignInBrowser private constructor(
    private val runtime: BrowserRuntime,
    private val windows: BrowserWindows,
) {
    @Volatile
    private var closed = false

    suspend fun awaitSignIn(): CapturedSignIn {
        var waitedForPage = 0
        while (true) {
            val page = nextPage()
            val cookie = runtime.youTubeCookie(page.origin) ?: continue
            if (!hasYouTubeLoginCookie(cookie)) continue
            // The cookie is set on the way back to YouTube Music; give the page a moment to
            // arrive, as it can say which account and visitor it is.
            val onYouTube = youTubeCookieOrigin(page.origin) != null && !page.loading
            if (!onYouTube && waitedForPage++ < PAGE_WAIT_POLLS) continue
            Log.i(TAG, "Sign-in cookie found")
            val fresh = runtime.youTubeCookie(page().origin) ?: cookie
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
     * the browser on to the web player. `sp_key` is taken too when it is there.
     */
    suspend fun awaitSpotifySignIn(): SpotifyCookies {
        var waitedForPage = 0
        while (true) {
            val page = nextPage()
            val header = runtime.cookiesAt(SPOTIFY_COOKIE_URL) ?: continue
            val cookies = spotifyCookieMap(header)
            val spDc = cookies["sp_dc"]?.takeIf { it.isNotBlank() } ?: continue
            // sp_key can come a moment later, on the web player's own page.
            if (cookies["sp_key"].isNullOrBlank() && page.loading && waitedForPage++ < PAGE_WAIT_POLLS) continue
            Log.i(TAG, "Spotify sign-in cookie found; cookie names: ${cookieNames(header)}")
            return SpotifyCookies(spDc, cookies["sp_key"].orEmpty())
        }
    }

    private fun found(value: String?) = if (value != null) "found" else "not found"

    private suspend fun nextPage(): Page {
        delay(POLL_MS)
        return page()
    }

    private suspend fun page(): Page {
        check(!closed) { "The sign-in window was closed" }
        val answer = windows.ask("signin", step("page"))
        check(!closed) { "The sign-in window was closed" }
        if (answer?.flag("open") != true) {
            throw BrowserInstallException(BrowserInstallException.Reason.START_FAILED, "The sign-in browser stopped")
        }
        return Page(answer.text("origin"), answer.flag("loading"))
    }

    /** The page's HTML, or null. */
    private suspend fun pageSource(): String? = windows.ask("signin", step("source"), SOURCE_TIMEOUT_MS)?.text("html")

    fun close() {
        if (closed) return
        closed = true
        windows.tell("signin", step("close"))
    }

    companion object {
        /** Opens [startUrl]: Google's sign-in for YouTube Music, or Spotify's ([SPOTIFY_LOGIN_URL]). */
        suspend fun open(
            runtime: BrowserRuntime,
            startUrl: String = YOUTUBE_LOGIN_URL,
        ): SignInBrowser {
            val windows = runtime.newClient()
            val browser = SignInBrowser(runtime, windows)
            try {
                val answer =
                    windows.ask(
                        "signin",
                        step("open") {
                            put("url", startUrl)
                            put("spotify", startUrl == SPOTIFY_LOGIN_URL)
                            put("proxy", proxyValue(runtime.proxy()))
                        },
                    )
                if (answer?.flag("ok") != true) {
                    throw BrowserInstallException(BrowserInstallException.Reason.START_FAILED, "The sign-in browser did not start")
                }
            } catch (error: Throwable) {
                browser.close()
                throw error
            }
            return browser
        }
    }
}

/** The app's proxy as the browser takes it when it starts; null without one. */
internal fun proxyValue(proxy: ProxyConfig?): JsonElement {
    if (proxy == null) return JsonNull
    // A blank or a quote would end the option and start another one.
    require(proxy.host.none { it.isWhitespace() || it == '"' }) { "The proxy host cannot be used" }
    val scheme = if (proxy.type == Proxy.Type.SOCKS) "socks5" else "http"
    val host = if (':' in proxy.host && !proxy.host.startsWith("[")) "[${proxy.host}]" else proxy.host
    return buildJsonObject {
        put("server", "$scheme://$host:${proxy.port}")
        put("user", proxy.username)
        put("password", proxy.password)
    }
}

// The two functions below are copied word for word from account/SignInBrowser.kt: they are plain text work.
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

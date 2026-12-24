/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.account
import app.yumadesktop.spotify.SpotifyCookies
import java.io.File
import okhttp3.OkHttpClient
/** Stand-ins with the names and shapes the logic uses; the rebuild makes them talk to WebView2. */
data class BrowserPackage(val url: String, val downloadBytes: Long, val sha512: String, val installedBytes: Long)
class BrowserInstallException(val reason: Reason, message: String, cause: Throwable? = null) : Exception(message, cause) {
    enum class Reason { NO_SPACE, NETWORK, BAD_DOWNLOAD, START_FAILED, RESTART_NEEDED }
}
class BrowserRuntime(installDir: File, profileDir: File, http: () -> OkHttpClient) {
    val pkg = BrowserPackage("", 0, "", 0)
    val isInstalled: Boolean get() = false
    suspend fun install(onDownload: (Long, Long) -> Unit, onUnpack: () -> Unit) = Unit
    suspend fun start() = Unit
    suspend fun newClient() = Unit
    suspend fun clearCookies() = Unit
    suspend fun removeLeftovers() = Unit
    fun close() = Unit
}
class CapturedSignIn(val cookie: String, val visitorData: String?, val dataSyncId: String?)
class SignInBrowser {
    suspend fun awaitSignIn(): CapturedSignIn = TODO()
    suspend fun awaitSpotifySignIn(): SpotifyCookies = TODO()
    fun close() = Unit
    companion object { suspend fun open(runtime: BrowserRuntime, startUrl: String = YOUTUBE_LOGIN_URL): SignInBrowser = TODO() }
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

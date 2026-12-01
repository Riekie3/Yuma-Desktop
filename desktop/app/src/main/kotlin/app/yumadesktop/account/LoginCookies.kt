/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/login/LoginScreen.kt
 * @ 525b6cf (sign-in address, cookie addresses, mergeYouTubeCookies, toYouTubeCookieOrigin).
 */
package app.yumadesktop.account

import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie
import java.net.URI

/** Google's sign-in page, which returns to YouTube Music afterwards. */
/** Spotify's sign-in page, going on to the web player (upstream's SpotifyAuth.LOGIN_URL). */
const val SPOTIFY_LOGIN_URL = "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"

const val YOUTUBE_LOGIN_URL = "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com"

/** Where YouTube Music's cookies are read from, in this order. */
val YOUTUBE_COOKIE_URLS =
    listOf(
        "https://music.youtube.com",
        "https://www.youtube.com",
        "https://youtube.com",
    )

/**
 * The addresses to read cookies for: the page's own YouTube address first (when it is one),
 * then [YOUTUBE_COOKIE_URLS].
 */
fun youTubeCookieUrls(currentUrl: String?): List<String> =
    (listOfNotNull(youTubeCookieOrigin(currentUrl)) + YOUTUBE_COOKIE_URLS).distinct()

/**
 * Joins the cookies read for each address (as `name=value; name=value`) into one cookie
 * header. Like Android, a name read again later replaces the earlier value. Null if none.
 */
fun mergeYouTubeCookies(cookiesPerUrl: List<String?>): String? {
    val cookieParts = linkedMapOf<String, String>()
    cookiesPerUrl.forEach { header ->
        header
            ?.split(";")
            ?.map(String::trim)
            ?.filter(String::isNotBlank)
            ?.forEach { part ->
                val separatorIndex = part.indexOf('=')
                if (separatorIndex <= 0) return@forEach
                val key = part.substring(0, separatorIndex).trim()
                val value = part.substring(separatorIndex + 1).trim()
                if (key.isNotEmpty()) {
                    cookieParts[key] = value
                }
            }
    }
    return cookieParts
        .takeIf { it.isNotEmpty() }
        ?.entries
        ?.joinToString(separator = "; ") { (key, value) -> "$key=$value" }
}

/** `https://<host>` when [url] is on youtube.com, else null. */
fun youTubeCookieOrigin(url: String?): String? {
    val parsed = url?.let { runCatching { URI(it) }.getOrNull() } ?: return null
    val host = parsed.host?.lowercase() ?: return null
    if (host != "youtube.com" && !host.endsWith(".youtube.com")) return null
    val scheme =
        parsed.scheme
            ?.takeIf { it.equals("https", ignoreCase = true) || it.equals("http", ignoreCase = true) }
            ?: "https"
    return "$scheme://$host"
}

/**
 * Cleans a cookie the user pasted: a whole `Cookie:` header line, quotes or line breaks
 * around it are fine. Null when it holds no YouTube sign-in cookie (`SAPISID` or similar).
 */
fun cleanPastedCookie(pasted: String): String? {
    var text = pasted.trim().removeSurrounding("\"").removeSurrounding("'").trim()
    if (text.startsWith("cookie:", ignoreCase = true)) text = text.substring("cookie:".length)
    val cookie =
        text
            .split('\n', '\r', ';')
            .map(String::trim)
            .filter { it.isNotEmpty() && it.indexOf('=') > 0 }
            .joinToString("; ")
    return cookie.takeIf { hasYouTubeLoginCookie(it) }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.spotify

import app.yumadesktop.account.DpapiBox
import app.yumadesktop.account.SecretBox
import app.yumadesktop.account.SignInMethod
import app.yumadesktop.platform.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The signed-in Spotify account (upstream keeps the same in its settings: `spotify_sp_dc`,
 * `spotify_sp_key`, `spotify_account_name`, `spotify_account_avatar_url`). [toString] hides
 * the cookies.
 */
@Serializable
data class SpotifyAccount(
    val spDc: String,
    val spKey: String = "",
    val name: String = "",
    val avatarUrl: String? = null,
    val method: SignInMethod = SignInMethod.BROWSER,
    val signedInAtMs: Long = 0,
) {
    val profile: SpotifyProfile
        get() = SpotifyProfile(name, avatarUrl, method)

    override fun toString() = "SpotifyAccount(name=<hidden>, cookies=<hidden>, method=$method)"
}

/** The parts of the Spotify account the screen may show. */
data class SpotifyProfile(
    val name: String,
    val avatarUrl: String?,
    val method: SignInMethod,
)

/**
 * The file `%APPDATA%\YumaDesktop\accounts\spotify.dat`: a short header, then the account
 * encrypted for the current Windows user (as the YouTube accounts, task 4.1). A file that can't
 * be opened is set aside as `spotify.dat.unreadable` and counts as signed out. Calls do file
 * work: use them off the UI thread.
 */
class SpotifyAccountStore(
    private val folder: File,
    private val box: SecretBox = DpapiBox,
) {
    private val file = File(folder, FILE_NAME)

    fun load(): SpotifyAccount? {
        if (!file.isFile) return null
        return try {
            val bytes = file.readBytes()
            if (bytes.size < HEADER.size || !bytes.copyOfRange(0, HEADER.size).contentEquals(HEADER)) {
                throw IOException("unknown file format")
            }
            val plain = box.open(bytes.copyOfRange(HEADER.size, bytes.size))
            try {
                json.decodeFromString(SpotifyAccount.serializer(), plain.decodeToString())
            } finally {
                plain.fill(0)
            }
        } catch (error: Exception) {
            // The message never holds the content: it is either encrypted or failed to parse.
            Log.w(TAG, "The saved Spotify account could not be opened (${error.javaClass.simpleName}); signed out")
            runCatching {
                Files.move(file.toPath(), File(folder, "$FILE_NAME.unreadable").toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            null
        }
    }

    fun save(account: SpotifyAccount) {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Could not create folder: $folder")
        val plain = json.encodeToString(SpotifyAccount.serializer(), account).toByteArray()
        val sealed =
            try {
                box.seal(plain)
            } finally {
                plain.fill(0)
            }
        val part = File(folder, "$FILE_NAME.part")
        part.writeBytes(HEADER + sealed)
        Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    fun delete() {
        if (file.exists() && !file.delete()) throw IOException("Could not delete the saved Spotify account")
    }

    companion object {
        private const val TAG = "spotify"
        const val FILE_NAME = "spotify.dat"
        private val HEADER = "YUMA-SPOTIFY-1\n".toByteArray()
        private val json = Json { ignoreUnknownKeys = true }
    }
}

/** The Spotify cookies the app keeps. [toString] hides them. */
class SpotifyCookies(
    val spDc: String,
    val spKey: String = "",
) {
    override fun toString() = "SpotifyCookies(<hidden>)"
}

/**
 * What the user pasted: the `sp_dc` value alone, or a cookie header (`Cookie:` line, quotes and
 * line breaks are fine) holding `sp_dc` and maybe `sp_key`. Null when there is no `sp_dc`.
 */
fun cleanPastedSpotifyCookie(pasted: String): SpotifyCookies? {
    var text = pasted.trim().removeSurrounding("\"").removeSurrounding("'").trim()
    if (text.startsWith("cookie:", ignoreCase = true)) text = text.substring("cookie:".length).trim()
    if (text.isEmpty()) return null
    if ('=' !in text) return text.takeIf { it.none(Char::isWhitespace) && it.length >= MIN_SP_DC }?.let { SpotifyCookies(it) }
    val parts = spotifyCookieMap(text)
    val spDc = parts["sp_dc"]?.takeIf { it.isNotBlank() } ?: return null
    return SpotifyCookies(spDc, parts["sp_key"].orEmpty())
}

/** `name=value; name=value` (or one per line) as a map; a later name replaces an earlier one. */
fun spotifyCookieMap(header: String): Map<String, String> =
    header
        .split(';', '\n', '\r')
        .map(String::trim)
        .filter { it.indexOf('=') > 0 }
        .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

// A real sp_dc is about 150 characters; this only keeps out obvious mistakes.
private const val MIN_SP_DC = 20

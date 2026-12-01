/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 *
 * Upstream keeps these in its settings (`lastfmSession`, `lastfmUsername`, `listenbrainz_token`).
 * Here the secret parts are kept encrypted for the Windows user, as the YouTube and Spotify
 * accounts are (hard rule 2: nothing secret in git, and nothing secret in plain text on disk).
 */
package app.yumadesktop.scrobble

import app.yumadesktop.account.DpapiBox
import app.yumadesktop.account.SecretBox
import app.yumadesktop.platform.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * What the user entered and what the two services gave back. [lastFmKey] and [lastFmSecret] are
 * the user's own Last.fm API account (nothing is bundled); [lastFmSession] is what a Last.fm
 * sign-in gives; [listenBrainzToken] is the user token of the ListenBrainz profile.
 * [toString] shows nothing but which parts are set.
 */
@Serializable
data class ScrobbleAccounts(
    val lastFmKey: String = "",
    val lastFmSecret: String = "",
    val lastFmSession: String = "",
    val lastFmUser: String = "",
    val listenBrainzToken: String = "",
    val listenBrainzUser: String = "",
) {
    /** The API key and secret are both there. */
    val lastFmConfigured: Boolean
        get() = lastFmKey.isNotBlank() && lastFmSecret.isNotBlank()

    /** Signed in to Last.fm: scrobbles can be sent. */
    val lastFmConnected: Boolean
        get() = lastFmConfigured && lastFmSession.isNotBlank()

    val listenBrainzConnected: Boolean
        get() = listenBrainzToken.isNotBlank()

    override fun toString() =
        "ScrobbleAccounts(lastFm=${if (lastFmConnected) "connected" else if (lastFmConfigured) "keys only" else "none"}, " +
            "listenBrainz=${if (listenBrainzConnected) "connected" else "none"})"
}

/**
 * The file `%APPDATA%\YumaDesktop\accounts\scrobbling.dat`: a short header, then the accounts
 * encrypted for the current Windows user. A file that can't be opened is set aside as
 * `scrobbling.dat.unreadable` and counts as nothing set. Calls do file work: use them off the UI
 * thread.
 */
class ScrobbleAccountStore(
    private val folder: File,
    private val box: SecretBox = DpapiBox,
) {
    private val file = File(folder, FILE_NAME)

    fun load(): ScrobbleAccounts {
        if (!file.isFile) return ScrobbleAccounts()
        return try {
            val bytes = file.readBytes()
            if (bytes.size < HEADER.size || !bytes.copyOfRange(0, HEADER.size).contentEquals(HEADER)) {
                throw IOException("unknown file format")
            }
            val plain = box.open(bytes.copyOfRange(HEADER.size, bytes.size))
            try {
                json.decodeFromString(ScrobbleAccounts.serializer(), plain.decodeToString())
            } finally {
                plain.fill(0)
            }
        } catch (error: Exception) {
            // The message never holds the content: it is either encrypted or failed to parse.
            Log.w(TAG, "The saved scrobbling accounts could not be opened (${error.javaClass.simpleName}); starting empty")
            runCatching {
                Files.move(file.toPath(), File(folder, "$FILE_NAME.unreadable").toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            ScrobbleAccounts()
        }
    }

    /** Saves [accounts]; nothing set at all removes the file. */
    fun save(accounts: ScrobbleAccounts) {
        if (accounts == ScrobbleAccounts()) {
            delete()
            return
        }
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Could not create folder: $folder")
        val plain = json.encodeToString(ScrobbleAccounts.serializer(), accounts).toByteArray()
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
        if (file.exists() && !file.delete()) throw IOException("Could not delete the saved scrobbling accounts")
    }

    companion object {
        private const val TAG = "scrobble"
        const val FILE_NAME = "scrobbling.dat"
        private val HEADER = "YUMA-SCROBBLE-1\n".toByteArray()
        private val json = Json { ignoreUnknownKeys = true }
    }
}

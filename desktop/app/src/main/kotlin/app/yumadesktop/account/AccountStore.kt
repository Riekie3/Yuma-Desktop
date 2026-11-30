/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.account

import app.yumadesktop.platform.Dpapi
import app.yumadesktop.platform.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** How the sign-in happened, shown in Settings. */
enum class SignInMethod { BROWSER, PASTED_COOKIE }

/**
 * A signed-in YouTube Music account: what Android keeps in its settings
 * (`InnerTubeCookieKey`, `VisitorDataKey`, `DataSyncIdKey`, `AccountNameKey`, ...).
 * [cookie] is the secret part; [toString] never shows it.
 */
@Serializable
data class YouTubeAccount(
    val cookie: String,
    val visitorData: String? = null,
    val dataSyncId: String,
    val name: String,
    val email: String? = null,
    val channelHandle: String? = null,
    val thumbnailUrl: String? = null,
    val method: SignInMethod = SignInMethod.BROWSER,
    val signedInAtMs: Long = 0,
) {
    val profile: AccountProfile
        get() = AccountProfile(name, email, channelHandle, thumbnailUrl, method)

    override fun toString() = "YouTubeAccount(method=$method, cookie=<hidden>)"
}

/** The parts of an account the screen may show. */
data class AccountProfile(
    val name: String,
    val email: String?,
    val channelHandle: String?,
    val thumbnailUrl: String?,
    val method: SignInMethod,
)

/** Saves and opens [SecretBox]-sealed data; Windows' DPAPI in the app. */
interface SecretBox {
    fun seal(plain: ByteArray): ByteArray

    fun open(sealed: ByteArray): ByteArray
}

object DpapiBox : SecretBox {
    // Not a secret: it only keeps these files apart from other programs' DPAPI data.
    private val entropy = "YumaDesktop/accounts/v1".toByteArray()

    override fun seal(plain: ByteArray) = Dpapi.protect(plain, entropy)

    override fun open(sealed: ByteArray) = Dpapi.unprotect(sealed, entropy)
}

/**
 * The account file `%APPDATA%\YumaDesktop\accounts\youtube.dat`: a short header, then the
 * account encrypted for the current Windows user. A file that can't be opened (copied from
 * another PC or user, or damaged) is set aside as `youtube.dat.unreadable` and treated as
 * signed out. Calls do file work: use them off the UI thread.
 */
class AccountStore(
    private val folder: File,
    private val box: SecretBox = DpapiBox,
) {
    private val file = File(folder, FILE_NAME)

    fun load(): YouTubeAccount? {
        if (!file.isFile) return null
        return try {
            val bytes = file.readBytes()
            if (bytes.size < HEADER.size || !bytes.copyOfRange(0, HEADER.size).contentEquals(HEADER)) {
                throw IOException("unknown file format")
            }
            val plain = box.open(bytes.copyOfRange(HEADER.size, bytes.size))
            try {
                json.decodeFromString<YouTubeAccount>(plain.decodeToString())
            } finally {
                plain.fill(0)
            }
        } catch (error: Exception) {
            // The message never holds the content: it is either encrypted or failed to parse.
            Log.w(TAG, "Saved account could not be opened (${error.javaClass.simpleName}); signed out")
            setAside()
            null
        }
    }

    fun save(account: YouTubeAccount) {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Could not create folder: $folder")
        val plain = json.encodeToString(YouTubeAccount.serializer(), account).toByteArray()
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
        if (file.exists() && !file.delete()) throw IOException("Could not delete the saved account")
    }

    private fun setAside() {
        runCatching {
            Files.move(file.toPath(), File(folder, "$FILE_NAME.unreadable").toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        private const val TAG = "account"
        const val FILE_NAME = "youtube.dat"
        private val HEADER = "YUMA-ACCOUNT-1\n".toByteArray()
        private val json = Json { ignoreUnknownKeys = true }
    }
}

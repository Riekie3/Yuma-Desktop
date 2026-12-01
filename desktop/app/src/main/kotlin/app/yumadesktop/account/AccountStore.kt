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
import java.security.MessageDigest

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
    /** Whether this account's library is synced and likes are sent to it (task 4.4; upstream `ytmSync`). */
    val ytmSync: Boolean = true,
    /** Ids of the playlists whose songs are synced, comma separated; empty means all (upstream `ytm_selected_playlists`). */
    val selectedYtmPlaylists: String = "",
) {
    /** Names the account in the app without showing the YouTube id. */
    val id: String
        get() = accountId(dataSyncId)

    val profile: AccountProfile
        get() = AccountProfile(name, email, channelHandle, thumbnailUrl, method)

    override fun toString() = "YouTubeAccount(method=$method, cookie=<hidden>)"
}

/** A short, stable name for an account, made from its YouTube id. */
fun accountId(dataSyncId: String): String =
    MessageDigest
        .getInstance("SHA-256")
        .digest(dataSyncId.toByteArray())
        .take(8)
        .joinToString("") { "%02x".format(it) }

/**
 * Every account saved on this PC (upstream's `SavedAccounts`) and which one is in use.
 * [activeId] is null when signed out: the others stay saved, to switch back to.
 */
@Serializable
data class AccountBook(
    val accounts: List<YouTubeAccount> = emptyList(),
    val activeId: String? = null,
) {
    val active: YouTubeAccount?
        get() = accounts.firstOrNull { it.id == activeId }

    fun find(id: String): YouTubeAccount? = accounts.firstOrNull { it.id == id }

    /** Adds or replaces [account] (same id keeps its place) and makes it the one in use. */
    fun signedIn(account: YouTubeAccount): AccountBook {
        val updated = accounts.map { if (it.id == account.id) account else it }
        val all = if (accounts.any { it.id == account.id }) updated else accounts + account
        return AccountBook(all, account.id)
    }

    fun changed(account: YouTubeAccount): AccountBook = copy(accounts = accounts.map { if (it.id == account.id) account else it })

    fun without(id: String): AccountBook =
        AccountBook(accounts.filterNot { it.id == id }, activeId.takeIf { it != id })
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
 * The account file `%APPDATA%\YumaDesktop\accounts\youtube.dat`: a short header, then every saved
 * account encrypted for the current Windows user. A file that can't be opened (copied from
 * another PC or user, or damaged) is set aside as `youtube.dat.unreadable` and treated as
 * signed out. The one-account file of task 4.1 is read as a book with that account in use.
 * Calls do file work: use them off the UI thread.
 */
class AccountStore(
    private val folder: File,
    private val box: SecretBox = DpapiBox,
) {
    private val file = File(folder, FILE_NAME)

    fun load(): AccountBook {
        if (!file.isFile) return AccountBook()
        return try {
            val bytes = file.readBytes()
            val header = listOf(HEADER, HEADER_ONE_ACCOUNT).firstOrNull { bytes.startsWith(it) }
                ?: throw IOException("unknown file format")
            val plain = box.open(bytes.copyOfRange(header.size, bytes.size))
            try {
                if (header === HEADER) {
                    json.decodeFromString<AccountBook>(plain.decodeToString())
                } else {
                    AccountBook().signedIn(json.decodeFromString<YouTubeAccount>(plain.decodeToString()))
                }
            } finally {
                plain.fill(0)
            }
        } catch (error: Exception) {
            // The message never holds the content: it is either encrypted or failed to parse.
            Log.w(TAG, "Saved accounts could not be opened (${error.javaClass.simpleName}); signed out")
            setAside()
            AccountBook()
        }
    }

    /** An empty book removes the file. */
    fun save(book: AccountBook) {
        if (book.accounts.isEmpty()) {
            delete()
            return
        }
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Could not create folder: $folder")
        val plain = json.encodeToString(AccountBook.serializer(), book).toByteArray()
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

    private fun ByteArray.startsWith(prefix: ByteArray) = size >= prefix.size && copyOfRange(0, prefix.size).contentEquals(prefix)

    companion object {
        private const val TAG = "account"
        const val FILE_NAME = "youtube.dat"
        private val HEADER = "YUMA-ACCOUNT-2\n".toByteArray()
        private val HEADER_ONE_ACCOUNT = "YUMA-ACCOUNT-1\n".toByteArray()
        private val json = Json { ignoreUnknownKeys = true }
    }
}

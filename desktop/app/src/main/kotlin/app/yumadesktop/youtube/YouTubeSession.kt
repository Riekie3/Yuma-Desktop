/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/App.kt and
 * app/init/AppAsyncInitializer.kt @ 525b6cf (locale and visitor data setup), and
 * app/src/main/kotlin/moe/rukamori/archivetune/auth/YouTubeLoginRepository.kt @ 525b6cf
 * (completeLogin, resolveRequiredDataSyncId, switchSavedAccount).
 */
package app.yumadesktop.youtube

import app.yumadesktop.account.AccountBook
import app.yumadesktop.account.AccountProfile
import app.yumadesktop.account.AccountStore
import app.yumadesktop.account.SignInMethod
import app.yumadesktop.account.YouTubeAccount
import app.yumadesktop.account.accountId
import app.yumadesktop.platform.Log
import app.yumadesktop.settings.ContentCountryKey
import app.yumadesktop.settings.ContentLanguageKey
import app.yumadesktop.settings.SYSTEM_DEFAULT
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.VisitorDataKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AccountInfo
import moe.rukamori.archivetune.innertube.models.YouTubeLocale
import moe.rukamori.archivetune.innertube.network.PlaybackAuthState
import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie
import java.io.IOException
import java.util.Locale

/**
 * The country (`gl`) and language (`hl`) to ask YouTube Music for: the saved settings, or else
 * the Windows locale when YouTube Music supports it, or else US English.
 */
fun contentLocale(
    system: Locale,
    countrySetting: String?,
    languageSetting: String?,
): YouTubeLocale {
    val languageTag = system.toLanguageTag().replace("-Hant", "")
    val country =
        countrySetting?.takeIf { it != SYSTEM_DEFAULT }
            ?: system.country.takeIf { it in CountryCodeToName }
            ?: "US"
    val language =
        languageSetting?.takeIf { it != SYSTEM_DEFAULT }
            ?: system.language.takeIf { it in LanguageCodeToName }
            ?: languageTag.takeIf { it in LanguageCodeToName }
            ?: "en"
    return YouTubeLocale(gl = country, hl = language)
}

/** The saved content language and country: what the pages read from YouTube Music depend on. */
val SettingsStore.contentChoices: Flow<Pair<String?, String?>>
    get() = data.map { it[ContentLanguageKey] to it[ContentCountryKey] }.distinctUntilChanged()

/**
 * The YouTube Music account checks done while signing in. [YouTubeAccountApi] asks YouTube;
 * tests use their own.
 */
interface AccountApi {
    suspend fun dataSyncId(): Result<String>

    suspend fun accountInfo(): Result<AccountInfo>
}

object YouTubeAccountApi : AccountApi {
    override suspend fun dataSyncId() = YouTube.accountDataSyncId()

    override suspend fun accountInfo() = YouTube.accountInfo()
}

/** Whether someone is signed in to YouTube Music. */
sealed interface AccountState {
    /** The saved account has not been read yet. */
    data object Unknown : AccountState

    data object SignedOut : AccountState

    data class SignedIn(
        val id: String,
        val profile: AccountProfile,
    ) : AccountState
}

/** An account saved on this PC, as the screen shows it. */
data class SavedAccount(
    val id: String,
    val profile: AccountProfile,
    /** The one in use. */
    val isActive: Boolean,
    /** Whether its library is synced and likes are sent to it. */
    val ytmSync: Boolean = true,
    /** Browse ids of the playlists whose songs are synced; empty means all. */
    val selectedPlaylists: Set<String> = emptySet(),
)

class SignInException(
    val reason: Reason,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    enum class Reason {
        /** No YouTube sign-in cookie (`SAPISID` or similar) in what was given. */
        NO_LOGIN_COOKIE,

        /** YouTube did not say which account (channel) the cookie belongs to. */
        NO_ACCOUNT_ID,

        /** YouTube did not accept the cookie, or answered something unexpected. */
        REFUSED,

        /** YouTube could not be reached. */
        NETWORK,

        /** The account could not be saved on this PC. */
        SAVE_FAILED,
    }
}

/**
 * Gets the shared [YouTube] client ready: signed in with the account in use (task 4.1), or as
 * an anonymous visitor. Call [prepare] before every request: it is cheap once done.
 * Signing in, switching accounts (task 4.3) and signing out go through here too, so the
 * account never changes mid-preparation.
 */
class YouTubeSession(
    private val settings: SettingsStore,
    private val systemLocale: Locale = Locale.getDefault(),
    private val accounts: AccountStore? = null,
    private val accountApi: AccountApi = YouTubeAccountApi,
    private val fetchVisitorData: suspend () -> Result<String> = { YouTube.visitorData() },
) {
    private val mutex = Mutex()
    private var accountsRead = false
    private var book = AccountBook()
    private val mutableAccountState = MutableStateFlow<AccountState>(AccountState.Unknown)
    private val mutableSavedAccounts = MutableStateFlow<List<SavedAccount>>(emptyList())

    /**
     * Counts the times the client was about to be given other sign-in details. A task that
     * talks to YouTube for one account compares it before using an answer.
     */
    @Volatile
    var accountChanges: Int = 0
        private set

    /** Who is signed in; [AccountState.Unknown] until [prepare] or [loadAccount] ran. */
    val accountState: StateFlow<AccountState> = mutableAccountState.asStateFlow()

    /** Every account saved on this PC, in the order they were added. */
    val savedAccounts: StateFlow<List<SavedAccount>> = mutableSavedAccounts.asStateFlow()

    suspend fun prepare() {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                YouTube.locale =
                    contentLocale(
                        systemLocale,
                        settings.get(ContentCountryKey),
                        settings.get(ContentLanguageKey),
                    )
                val signedIn = applySavedAccount()
                if (!signedIn) {
                    YouTube.visitorData = settings.get(VisitorDataKey)?.takeIf { it.isUsable() } ?: newVisitorData()
                }
            }
        }
    }

    /** Reads the saved accounts (the first time only) and signs the client in with the one in use. No network. */
    suspend fun loadAccount() {
        mutex.withLock { withContext(Dispatchers.IO) { applySavedAccount() } }
    }

    /**
     * Signs in with a YouTube [cookie] header, as Android's `completeLogin` does: asks YouTube
     * which account it belongs to and for the account's name and picture, then saves it
     * (encrypted) next to the other saved accounts and uses it. Signing in to a saved account
     * again replaces its cookie and keeps its settings. On failure nothing changes.
     * [visitorData] and [dataSyncId] are what the sign-in page said, if it said anything.
     */
    suspend fun signIn(
        cookie: String,
        method: SignInMethod,
        visitorData: String? = null,
        dataSyncId: String? = null,
    ): AccountProfile =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                val cleanCookie = cookie.trim()
                if (!hasYouTubeLoginCookie(cleanCookie)) {
                    throw SignInException(SignInException.Reason.NO_LOGIN_COOKIE, "No YouTube sign-in cookie")
                }
                applySavedAccount() // read the old file first, so it can't come back over the new one
                val before = YouTube.authState
                try {
                    val initial =
                        before
                            .copy(
                                cookie = cleanCookie,
                                visitorData = visitorData?.takeIf { it.isUsable() } ?: before.visitorData,
                                dataSyncId = dataSyncId,
                            ).normalized()
                    accountChanges++
                    YouTube.authState = initial
                    val youTubeId =
                        accountApi
                            .dataSyncId()
                            .getOrElse { error ->
                                rethrowIfCancelled(error)
                                Log.w(TAG, "Account id lookup failed: ${describe(error)}")
                                null
                            }.normalizedDataSyncId()
                            ?: initial.dataSyncId?.also { Log.i(TAG, "Using the account id from the sign-in page") }
                            ?: throw SignInException(SignInException.Reason.NO_ACCOUNT_ID, "YouTube did not name the account")
                    val resolved = initial.copy(dataSyncId = youTubeId).normalized()
                    YouTube.authState = resolved
                    val info =
                        accountApi.accountInfo().getOrElse { error ->
                            rethrowIfCancelled(error)
                            Log.w(TAG, "Account details lookup failed: ${describe(error)}")
                            throw if (error.isNetworkFailure()) {
                                SignInException(SignInException.Reason.NETWORK, "Could not reach YouTube", error)
                            } else {
                                SignInException(SignInException.Reason.REFUSED, "YouTube did not accept the sign-in", error)
                            }
                        }
                    val known = book.find(accountId(youTubeId))
                    val signedIn =
                        YouTubeAccount(
                            cookie = cleanCookie,
                            visitorData = resolved.visitorData,
                            dataSyncId = youTubeId,
                            name = info.name,
                            email = info.email?.takeIf { it.isNotBlank() },
                            channelHandle = info.channelHandle?.takeIf { it.isNotBlank() },
                            thumbnailUrl = info.thumbnailUrl?.takeIf { it.isNotBlank() },
                            method = method,
                            signedInAtMs = System.currentTimeMillis(),
                            ytmSync = known?.ytmSync ?: true,
                            selectedYtmPlaylists = known?.selectedYtmPlaylists.orEmpty(),
                        )
                    keep(book.signedIn(signedIn))
                    Log.i(TAG, "Signed in to YouTube Music (${method.name.lowercase()})")
                    signedIn.profile
                } catch (error: Throwable) {
                    YouTube.authState = before
                    throw error
                }
            }
        }

    /** Uses another saved account from now on. No network: its cookie is already here. */
    suspend fun switchTo(id: String) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                applySavedAccount()
                if (book.activeId == id || book.find(id) == null) return@withContext
                accountChanges++
                keep(book.copy(activeId = id))
                applySavedAccount()
                Log.i(TAG, "Switched YouTube Music account")
            }
        }
    }

    /**
     * Signs out: forgets the account in use on this PC and goes back to the anonymous visitor.
     * Other saved accounts stay, to switch to.
     */
    suspend fun signOut() {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                applySavedAccount()
                book.activeId?.let { forget(it) }
                becomeVisitor()
                Log.i(TAG, "Signed out of YouTube Music")
            }
        }
    }

    /** Forgets a saved account on this PC; if it is the one in use, this signs out. */
    suspend fun remove(id: String) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                applySavedAccount()
                if (book.find(id) == null) return@withContext
                val wasActive = book.activeId == id
                forget(id)
                if (wasActive) becomeVisitor()
                Log.i(TAG, "Removed a saved YouTube Music account")
            }
        }
    }

    /** Switches the sync of a saved account on or off. */
    suspend fun setSync(
        id: String,
        enabled: Boolean,
    ) = change(id) { it.copy(ytmSync = enabled) }

    /** The playlists of a saved account whose songs are synced; empty means all. */
    suspend fun setSelectedPlaylists(
        id: String,
        browseIds: Set<String>,
    ) = change(id) { it.copy(selectedYtmPlaylists = browseIds.sorted().joinToString(",")) }

    private suspend fun change(
        id: String,
        edit: (YouTubeAccount) -> YouTubeAccount,
    ) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                applySavedAccount()
                val account = book.find(id) ?: return@withContext
                keep(book.changed(edit(account)))
            }
        }
    }

    private fun forget(id: String) {
        if (book.activeId == id) accountChanges++
        keep(book.without(id))
    }

    /** Saves the accounts, then uses and shows them; nothing changes if saving fails. */
    private fun keep(updated: AccountBook) {
        try {
            accounts?.save(updated)
        } catch (error: IOException) {
            throw SignInException(SignInException.Reason.SAVE_FAILED, "Could not save the account", error)
        }
        book = updated
        publish()
    }

    private suspend fun becomeVisitor() {
        val visitor = settings.get(VisitorDataKey)?.takeIf { it.isUsable() }
        YouTube.authState = YouTube.authState.copy(cookie = null, dataSyncId = null, visitorData = visitor)
    }

    /** Signs the client in with the account in use, if there is one. Holds [mutex]. */
    private fun applySavedAccount(): Boolean {
        if (!accountsRead) {
            book = accounts?.load() ?: AccountBook()
            accountsRead = true
            publish()
        }
        val saved = book.active ?: return false
        val wanted =
            YouTube.authState
                .copy(cookie = saved.cookie, visitorData = saved.visitorData, dataSyncId = saved.dataSyncId)
                .normalized()
        if (YouTube.authState != wanted) YouTube.authState = wanted
        return true
    }

    private fun publish() {
        mutableSavedAccounts.value =
            book.accounts.map { saved ->
                SavedAccount(
                    id = saved.id,
                    profile = saved.profile,
                    isActive = saved.id == book.activeId,
                    ytmSync = saved.ytmSync,
                    selectedPlaylists = saved.selectedYtmPlaylists.split(',').filter { it.isNotBlank() }.toSet(),
                )
            }
        mutableAccountState.value =
            book.active?.let { AccountState.SignedIn(it.id, it.profile) } ?: AccountState.SignedOut
    }

    /**
     * The anonymous id YouTube uses for signed-out visitors. Without it requests still work,
     * so a failure (for example when offline) is only logged and retried next time.
     */
    private suspend fun newVisitorData(): String? {
        val result = fetchVisitorData()
        result.exceptionOrNull()?.let { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Could not get visitor data", error)
        }
        return result.getOrNull()?.takeIf { it.isUsable() }?.also { settings.set(VisitorDataKey, it) }
    }

    private fun String.isUsable() = isNotBlank() && this != "null"

    private fun String?.normalizedDataSyncId(): String? = PlaybackAuthState(dataSyncId = this).normalized().dataSyncId

    private fun rethrowIfCancelled(error: Throwable): Nothing? {
        if (error is CancellationException) throw error
        return null
    }

    /**
     * An error for the log: its kind and the start of its message. Parser messages can quote
     * the answer, which may hold the account's name, so that part is cut off.
     */
    private fun describe(error: Throwable): String {
        val message =
            error.message
                ?.substringBefore("JSON input")
                ?.lineSequence()
                ?.firstOrNull()
                ?.take(160)
                .orEmpty()
        return "${error.javaClass.simpleName}: $message"
    }

    private fun Throwable.isNetworkFailure(): Boolean = generateSequence(this) { it.cause }.any { it is IOException }

    private companion object {
        const val TAG = "youtube"
    }
}

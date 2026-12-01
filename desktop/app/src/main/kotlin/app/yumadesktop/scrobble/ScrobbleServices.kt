/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/scrobbling/LastFmSettingsRepository.kt
 * @ 525b6cf, using the `lastfm` module unchanged. Changed for the desktop: the user's own API
 * key and secret are entered in Settings (upstream builds its own into the app); signing in
 * uses Last.fm's web page (`auth.getToken`, then `auth.getSession`) so the app never sees the
 * Last.fm password (upstream asks for it for `auth.getMobileSession`); only Last.fm itself is
 * offered, not Libre.fm or a custom address; the secrets are kept encrypted.
 */
package app.yumadesktop.scrobble

import app.yumadesktop.platform.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.lastfm.LastFM
import java.io.IOException

/** A Last.fm sign-in that was started: the page the user must open, and the token it will approve. */
class LastFmSignIn(
    val url: String,
    internal val token: String,
) {
    override fun toString() = "LastFmSignIn(<hidden>)"
}

/** Last.fm answered with an error. [code] is Last.fm's own number (4: wrong key, 14: not approved yet, ...). */
class LastFmProblem(
    val code: Int,
    message: String,
) : IOException(message)

/**
 * The accounts for scrobbling (tasks 7.1 and 7.2): what is saved, signing in and out, and the
 * calls that send scrobbles. One at a time: the `lastfm` module holds its settings globally.
 */
class ScrobbleServices(
    private val store: ScrobbleAccountStore?,
    private val listenBrainz: ListenBrainzClient,
    private val lastFmEndpoint: String = LastFM.DEFAULT_API_ENDPOINT,
) {
    private val mutex = Mutex()
    private var read = false
    private val mutableAccounts = MutableStateFlow(ScrobbleAccounts())

    val accounts: StateFlow<ScrobbleAccounts> = mutableAccounts.asStateFlow()

    /** Reads the saved accounts (the first time only). No network. */
    suspend fun load() {
        mutex.withLock { withContext(Dispatchers.IO) { readSaved() } }
    }

    /** Saves the Last.fm API key and secret. New ones end the sign-in made with the old ones. */
    suspend fun saveLastFmKeys(
        key: String,
        secret: String,
    ) {
        change { current ->
            val newKey = key.trim()
            val newSecret = secret.trim()
            if (newKey == current.lastFmKey && newSecret == current.lastFmSecret) {
                current
            } else {
                current.copy(lastFmKey = newKey, lastFmSecret = newSecret, lastFmSession = "", lastFmUser = "")
            }
        }
    }

    /** Asks Last.fm for a token; the user then approves it on [LastFmSignIn.url]. */
    suspend fun startLastFmSignIn(): Result<LastFmSignIn> =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                readSaved()
                val saved = mutableAccounts.value
                if (!saved.lastFmConfigured) return@withContext Result.failure(IllegalStateException("No Last.fm API key"))
                useLastFm(saved, withSession = false)
                guarded("Last.fm token") { LastFM.getToken().getOrThrow().token }
                    .map { token -> LastFmSignIn(LastFM.getAuthUrl(token), token) }
            }
        }

    /** After the user approved: turns the token into a session and saves it. Returns the user name. */
    suspend fun finishLastFmSignIn(signIn: LastFmSignIn): Result<String> =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                readSaved()
                val saved = mutableAccounts.value
                if (!saved.lastFmConfigured) return@withContext Result.failure(IllegalStateException("No Last.fm API key"))
                useLastFm(saved, withSession = false)
                val signedIn = guarded("Last.fm session") { LastFM.getSession(signIn.token).getOrThrow().session }
                signedIn.mapCatching { session ->
                    save(saved.copy(lastFmSession = session.key, lastFmUser = session.name))
                    Log.i(TAG, "Signed in to Last.fm")
                    session.name
                }
            }
        }

    suspend fun lastFmSignOut() {
        change { it.copy(lastFmSession = "", lastFmUser = "") }
        Log.i(TAG, "Signed out of Last.fm")
    }

    /** Checks the token with ListenBrainz and saves it. Returns the user it belongs to. */
    suspend fun connectListenBrainz(token: String): Result<String> =
        try {
            val trimmed = token.trim()
            val user = listenBrainz.validate(trimmed)
            change { it.copy(listenBrainzToken = trimmed, listenBrainzUser = user) }
            Log.i(TAG, "Connected to ListenBrainz")
            Result.success(user)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "ListenBrainz did not accept the token: ${error.javaClass.simpleName}")
            Result.failure(error)
        }

    suspend fun listenBrainzSignOut() {
        change { it.copy(listenBrainzToken = "", listenBrainzUser = "") }
        Log.i(TAG, "Disconnected from ListenBrainz")
    }

    // ---- what the targets send ----

    internal suspend fun lastFmNowPlaying(play: ScrobblePlay) {
        withLastFm {
            LastFM
                .updateNowPlaying(
                    artist = play.artist,
                    track = play.title,
                    album = play.album,
                    duration = play.durationSeconds,
                ).getOrThrow()
        }
    }

    internal suspend fun lastFmScrobble(play: ScrobblePlay) {
        withLastFm {
            LastFM
                .scrobble(
                    artist = play.artist,
                    track = play.title,
                    timestamp = play.startedAtSeconds,
                    album = play.album,
                    duration = play.durationSeconds,
                ).getOrThrow()
        }
    }

    internal suspend fun listenBrainzNowPlaying(play: ScrobblePlay) {
        val token = accounts.value.listenBrainzToken.takeIf { it.isNotBlank() } ?: return
        listenBrainz.playingNow(token, play)
    }

    internal suspend fun listenBrainzListen(play: ScrobblePlay) {
        val token = accounts.value.listenBrainzToken.takeIf { it.isNotBlank() } ?: return
        listenBrainz.listen(token, play)
    }

    // ---- inside ----

    private suspend fun <T> withLastFm(call: suspend () -> T): T =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                readSaved()
                val saved = mutableAccounts.value
                check(saved.lastFmConnected) { "Not signed in to Last.fm" }
                useLastFm(saved, withSession = true)
                call()
            }
        }

    /** Holds [mutex]. Gives the `lastfm` module this account's settings. */
    private fun useLastFm(
        saved: ScrobbleAccounts,
        withSession: Boolean,
    ) {
        LastFM.configure(
            endpoint = lastFmEndpoint,
            apiKey = saved.lastFmKey,
            secret = saved.lastFmSecret,
            sessionKey = saved.lastFmSession.takeIf { withSession && it.isNotBlank() },
        )
    }

    /** Runs a Last.fm call; its errors become [LastFmProblem] and the log gets the kind only. */
    private suspend fun <T> guarded(
        what: String,
        call: suspend () -> T,
    ): Result<T> =
        try {
            Result.success(call())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val problem = (error as? LastFM.LastFmException)?.let { LastFmProblem(it.code, "Last.fm said ${it.code}") }
            Log.w(TAG, "$what failed: ${problem?.message ?: error.javaClass.simpleName}")
            Result.failure(problem ?: error)
        }

    private suspend fun change(edit: (ScrobbleAccounts) -> ScrobbleAccounts) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                readSaved()
                save(edit(mutableAccounts.value))
            }
        }
    }

    /** Holds [mutex]. */
    private fun save(next: ScrobbleAccounts) {
        if (next == mutableAccounts.value) return
        store?.save(next)
        mutableAccounts.value = next
    }

    /** Holds [mutex]. */
    private fun readSaved() {
        if (read) return
        mutableAccounts.value = store?.load() ?: ScrobbleAccounts()
        read = true
    }

    private companion object {
        const val TAG = "scrobble"
    }
}

/** Last.fm as a place to send scrobbles to. */
class LastFmTarget(
    private val services: ScrobbleServices,
) : ScrobbleTarget {
    override val name = "Last.fm"

    override fun scrobbles(settings: ScrobbleSettings) = settings.lastFm && services.accounts.value.lastFmConnected

    override fun sendsNowPlaying(settings: ScrobbleSettings) = scrobbles(settings) && settings.lastFmNowPlaying

    override suspend fun nowPlaying(play: ScrobblePlay) = services.lastFmNowPlaying(play)

    override suspend fun scrobble(play: ScrobblePlay) = services.lastFmScrobble(play)
}

/** ListenBrainz as a place to send listens to. */
class ListenBrainzTarget(
    private val services: ScrobbleServices,
) : ScrobbleTarget {
    override val name = "ListenBrainz"

    override fun scrobbles(settings: ScrobbleSettings) = settings.listenBrainz && services.accounts.value.listenBrainzConnected

    // As on Android, ListenBrainz always hears what is playing when it is switched on.
    override fun sendsNowPlaying(settings: ScrobbleSettings) = scrobbles(settings)

    override suspend fun nowPlaying(play: ScrobblePlay) = services.listenBrainzNowPlaying(play)

    override suspend fun scrobble(play: ScrobblePlay) = services.listenBrainzListen(play)
}

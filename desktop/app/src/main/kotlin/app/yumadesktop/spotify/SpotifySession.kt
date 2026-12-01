/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/spotify/library/SpotifySessionRepository.kt
 * and spotify/sync/SpotifyTokenManager.kt @ 525b6cf (cookie to access token, profile, token
 * refresh with a one-minute margin, one retry after a refused token). Changed for the desktop:
 * the account is kept encrypted in its own file; the access token is kept in memory only.
 */
package app.yumadesktop.spotify

import app.yumadesktop.account.SignInMethod
import app.yumadesktop.platform.Log
import app.yumadesktop.youtube.SignInException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** Whether someone is signed in to Spotify. */
sealed interface SpotifyState {
    /** The saved account has not been read yet. */
    data object Unknown : SpotifyState

    data object SignedOut : SpotifyState

    data class SignedIn(
        val profile: SpotifyProfile,
    ) : SpotifyState
}

/**
 * The Spotify account (task 4.6): signing in with the `sp_dc` cookie, keeping an access token
 * fresh, and reading the account's playlists. One account, as on Android.
 */
class SpotifySession(
    private val store: SpotifyAccountStore?,
    private val web: SpotifyWeb = SpotifyCoreWeb,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private var read = false
    private var account: SpotifyAccount? = null
    private var token: SpotifyToken? = null
    private val mutableState = MutableStateFlow<SpotifyState>(SpotifyState.Unknown)

    val state: StateFlow<SpotifyState> = mutableState.asStateFlow()

    /** Reads the saved account (the first time only). No network. */
    suspend fun load() {
        mutex.withLock { withContext(Dispatchers.IO) { readSaved() } }
    }

    /**
     * Signs in with Spotify's cookies, as Android's `connectWithCookies`: gets an access token
     * (Spotify refuses a cookie that is not signed in), reads the account's name and picture,
     * then saves it encrypted. On failure nothing changes.
     */
    suspend fun signIn(
        cookies: SpotifyCookies,
        method: SignInMethod,
    ): SpotifyProfile =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                readSaved()
                if (cookies.spDc.isBlank()) {
                    throw SignInException(SignInException.Reason.NO_LOGIN_COOKIE, "No sp_dc cookie")
                }
                val fresh = web.token(cookies.spDc, cookies.spKey).getOrElse { throw problem(it) }
                // The name is a nicety: without it the account still works (as on Android).
                val details =
                    web.profile(fresh.accessToken).getOrElse { error ->
                        rethrowIfCancelled(error)
                        Log.w(TAG, "Spotify account details lookup failed: ${describe(error)}")
                        null
                    }
                val signedIn =
                    SpotifyAccount(
                        spDc = cookies.spDc,
                        spKey = cookies.spKey,
                        name = details?.name.orEmpty(),
                        avatarUrl = details?.avatarUrl,
                        method = method,
                        signedInAtMs = now(),
                    )
                try {
                    store?.save(signedIn)
                } catch (error: IOException) {
                    throw SignInException(SignInException.Reason.SAVE_FAILED, "Could not save the Spotify account", error)
                }
                account = signedIn
                token = fresh
                publish()
                Log.i(TAG, "Signed in to Spotify (${method.name.lowercase()})")
                signedIn.profile
            }
        }

    /** Forgets the account on this PC. */
    suspend fun signOut() {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                store?.delete()
                account = null
                token = null
                read = true
                publish()
                Log.i(TAG, "Signed out of Spotify")
            }
        }
    }

    /** The account's playlists, as Spotify's library lists them. */
    suspend fun playlists(): Result<List<SpotifyPlaylistSummary>> =
        try {
            Result.success(withToken { web.playlists(it).getOrThrow() })
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Spotify playlists could not be loaded: ${describe(error)}")
            Result.failure(error)
        }

    /** The songs of one playlist ([SPOTIFY_LIKED_ID]: the liked songs), read to the end. */
    suspend fun playlistTracks(playlistId: String): Result<List<SpotifySong>> =
        try {
            val all = mutableListOf<SpotifySong>()
            var offset = 0
            for (page in 0 until MAX_TRACK_PAGES) {
                val answer =
                    withToken {
                        if (playlistId == SPOTIFY_LIKED_ID) {
                            web.likedTracks(it, offset).getOrThrow()
                        } else {
                            web.playlistTracks(it, playlistId, offset).getOrThrow()
                        }
                    }
                all += answer.songs
                offset += answer.read
                if (answer.read == 0 || offset >= answer.total) break
            }
            Result.success(all)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Spotify playlist songs could not be loaded: ${describe(error)}")
            Result.failure(error)
        }

    /**
     * Runs [block] with a valid access token. A token Spotify refuses is renewed once from the
     * cookie (Android's `spotifyCallWithTokenRetry`).
     */
    private suspend fun <T> withToken(block: suspend (String) -> T): T {
        val first = currentToken(renew = false)
        return try {
            block(first)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (!error.isRefused()) throw error
            block(currentToken(renew = true, refused = first))
        }
    }

    private suspend fun currentToken(
        renew: Boolean,
        refused: String? = null,
    ): String =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                readSaved()
                val saved = account ?: throw IllegalStateException("Not signed in to Spotify")
                val held = token
                val stillGood = held != null && held.expiresAtMs > now() + EXPIRY_MARGIN_MS
                // Another call may have renewed it meanwhile.
                if (stillGood && (!renew || held.accessToken != refused)) return@withContext held.accessToken
                val fresh = web.token(saved.spDc, saved.spKey).getOrElse { throw problem(it) }
                token = fresh
                fresh.accessToken
            }
        }

    /** Holds [mutex]. */
    private fun readSaved() {
        if (read) return
        account = store?.load()
        read = true
        publish()
    }

    private fun publish() {
        mutableState.value = account?.let { SpotifyState.SignedIn(it.profile) } ?: SpotifyState.SignedOut
    }

    private fun problem(error: Throwable): Throwable {
        rethrowIfCancelled(error)
        Log.w(TAG, "Spotify token request failed: ${describe(error)}")
        return when {
            error is SignInException -> error
            error.isNetworkFailure() -> SignInException(SignInException.Reason.NETWORK, "Could not reach Spotify", error)
            else -> SignInException(SignInException.Reason.REFUSED, "Spotify did not accept the sign-in", error)
        }
    }

    private fun rethrowIfCancelled(error: Throwable) {
        if (error is CancellationException) throw error
    }

    private companion object {
        const val TAG = "spotify"
        const val EXPIRY_MARGIN_MS = 60_000L

        // 100 songs a page: 100 pages are 10,000 songs.
        const val MAX_TRACK_PAGES = 100
    }
}

/** Spotify said the token is not (or no longer) good. */
internal fun Throwable.isRefused(): Boolean = (this as? SpotifyHttpException)?.status == 401

private fun Throwable.isNetworkFailure(): Boolean =
    generateSequence(this) { it.cause }.any { it is IOException || (it as? SpotifyHttpException)?.status == 503 }

/**
 * An error for the log: its kind and the start of its message. Spotify's error messages can
 * quote the answer, so they are cut short; they never hold the cookies.
 */
internal fun describe(error: Throwable): String {
    val message =
        error.message
            ?.lineSequence()
            ?.firstOrNull()
            ?.take(160)
            .orEmpty()
    return "${error.javaClass.simpleName}: $message"
}

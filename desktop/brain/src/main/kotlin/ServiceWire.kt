/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The messages of lyrics, accounts and services (step R1.7). The other half is
// desktop/rust/crates/yd-bridge/src/services.rs. Cookies, keys and tokens only travel from the
// window to the brain, and are never logged.
package app.yumadesktop.brain

import app.yumadesktop.player.Track
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A watch, command or question of [app.yumadesktop.brain.topics.ServiceTopics]. */
sealed interface ServiceWatch : Watch

sealed interface ServiceCommand : Command

sealed interface ServiceAsk : Ask

/** A question that failed for a reason the window can name: [code] travels as the error. */
class AskFailed(val code: String) : Exception(code)

// Watches.

@Serializable
@SerialName("lyrics")
data class WatchLyrics(override val sub: Int, val song: Track) : ServiceWatch

@Serializable
@SerialName("accounts")
data class WatchAccounts(override val sub: Int) : ServiceWatch

@Serializable
@SerialName("signin")
data class WatchSignIn(override val sub: Int) : ServiceWatch

@Serializable
@SerialName("sync")
data class WatchSync(override val sub: Int) : ServiceWatch

@Serializable
@SerialName("spotify")
data class WatchSpotify(override val sub: Int) : ServiceWatch

@Serializable
@SerialName("scrobble")
data class WatchScrobble(override val sub: Int) : ServiceWatch

@Serializable
@SerialName("playlist_copy")
data class WatchPlaylistCopy(override val sub: Int) : ServiceWatch

@Serializable
@SerialName("update")
data class WatchUpdate(override val sub: Int) : ServiceWatch

@Serializable
@SerialName("storage")
data class WatchStorage(override val sub: Int) : ServiceWatch

// Commands.

@Serializable
@SerialName("lyrics_search_again")
data class LyricsSearchAgain(val song: Track) : ServiceCommand

@Serializable
@SerialName("translate")
data class Translate(val on: Boolean) : ServiceCommand

/** A cookie pasted by the user. [service] is "youtube" or "spotify". */
@Serializable
@SerialName("signin_cookie")
data class SignInCookie(val service: String, val cookie: String) : ServiceCommand {
    override fun toString() = "SignInCookie($service, <hidden>)"
}

@Serializable
@SerialName("signin_cancel")
data object SignInCancel : ServiceCommand

/** "Sign in": the sign-in window. [service] is "youtube" or "spotify". */
@Serializable
@SerialName("signin_browser")
data class SignInWithBrowser(val service: String) : ServiceCommand

@Serializable
@SerialName("switch_account")
data class SwitchAccount(val id: String) : ServiceCommand

@Serializable
@SerialName("sign_out")
data object SignOut : ServiceCommand

@Serializable
@SerialName("remove_account")
data class RemoveAccount(val id: String) : ServiceCommand

@Serializable
@SerialName("spotify_sign_out")
data object SpotifySignOut : ServiceCommand

@Serializable
@SerialName("sync_now")
data object SyncNow : ServiceCommand

@Serializable
@SerialName("sync_stop")
data object SyncStop : ServiceCommand

@Serializable
@SerialName("sync_enabled")
data class SyncEnabled(val id: String, val enabled: Boolean) : ServiceCommand

@Serializable
@SerialName("sync_playlists")
data class SyncPlaylists(val id: String, val ids: List<String>) : ServiceCommand

@Serializable
@SerialName("lastfm_keys")
data class LastFmKeys(val key: String, val secret: String) : ServiceCommand {
    override fun toString() = "LastFmKeys(<hidden>)"
}

@Serializable
@SerialName("lastfm_sign_out")
data object LastFmSignOut : ServiceCommand

@Serializable
@SerialName("listenbrainz_sign_out")
data object ListenBrainzSignOut : ServiceCommand

/** [destination]: "youtube" or "local" (a new playlist named [target]) or "existing" ([target] is its id). */
@Serializable
@SerialName("copy_start")
data class CopyStart(
    val playlistId: String,
    val name: String,
    val picture: String?,
    val destination: String,
    val target: String,
) : ServiceCommand

@Serializable
@SerialName("copy_retry")
data object CopyRetry : ServiceCommand

@Serializable
@SerialName("copy_dismiss")
data object CopyDismiss : ServiceCommand

@Serializable
@SerialName("update_dismiss")
data object UpdateDismiss : ServiceCommand

// Questions.

@Serializable
@SerialName("spotify_playlists")
data class AskSpotifyPlaylists(override val req: Int) : ServiceAsk

/** Answers with the address to open in the browser; "lastfm_finish" follows. */
@Serializable
@SerialName("lastfm_start")
data class AskLastFmStart(override val req: Int) : ServiceAsk

@Serializable
@SerialName("lastfm_finish")
data class AskLastFmFinish(override val req: Int) : ServiceAsk

@Serializable
@SerialName("listenbrainz_connect")
data class AskListenBrainz(override val req: Int, val token: String) : ServiceAsk {
    override fun toString() = "AskListenBrainz($req, <hidden>)"
}

@Serializable
@SerialName("update_check")
data class AskUpdateCheck(override val req: Int) : ServiceAsk

@Serializable
@SerialName("translator_languages")
data class AskTranslatorLanguages(override val req: Int) : ServiceAsk

// Values.

@Serializable
data class LyricsWord(val text: String, val start: Double, val end: Double, val background: Boolean)

@Serializable
data class LyricsLine(
    /** Milliseconds; -1 for lyrics without times. */
    val time: Long,
    val text: String,
    val duration: Long,
    val instrumental: Boolean,
    val agent: String?,
    val words: List<LyricsWord>?,
    val translation: String?,
    val romanized: String?,
)

@Serializable
data class LyricsValue(
    /** The song's id. */
    val id: String,
    /** "loading", "not_found" or "found". */
    val state: String,
    val synced: Boolean,
    /** "off", "working", "done" or "failed". */
    val translating: String,
    val lines: List<LyricsLine>,
)

@Serializable
data class AccountRow(
    val id: String,
    val name: String,
    val email: String?,
    val handle: String?,
    val picture: String?,
    val active: Boolean,
    val sync: Boolean,
    val playlists: List<String>,
    /** Signed in in the browser; otherwise with a pasted cookie. */
    val browser: Boolean,
)

@Serializable
data class AccountsValue(
    /** "unknown" (still reading), "signed_out" or "signed_in". */
    val state: String,
    /** The account in use. */
    val id: String?,
    val accounts: List<AccountRow>,
)

@Serializable
data class SignInValue(
    /** The name of a SignInController.State, such as "idle" or "checking". */
    val state: String,
    /** "youtube" or "spotify". */
    val service: String,
    /** A SignInProblem, when the state is "failed". */
    val problem: String?,
    val doneBytes: Long,
    val totalBytes: Long,
)

@Serializable
data class SyncPlaylistRow(val browseId: String, val name: String)

@Serializable
data class SyncValue(
    /** "idle", "running", "done" or "failed". */
    val state: String,
    /** The SyncPart being done. */
    val part: String?,
    /** After "done": how many of each SyncPart. */
    val counts: Map<String, Int>,
    val failed: List<String>,
    val skipped: Int,
    /** Every playlist that can be chosen for the sync. */
    val playlists: List<SyncPlaylistRow>,
)

@Serializable
data class SpotifyValue(
    /** "unknown", "signed_out" or "signed_in". */
    val state: String,
    val name: String?,
    val picture: String?,
    /** Signed in in the browser; otherwise with a pasted cookie. */
    val browser: Boolean,
)

@Serializable
data class ScrobbleValue(
    /** A key and secret are saved. They are not sent. */
    val lastFmKeys: Boolean,
    /** The name, when connected. */
    val lastFmUser: String?,
    val listenBrainzUser: String?,
)

@Serializable
data class CopyFailureRow(val title: String, val artist: String, val reason: String)

@Serializable
data class CopyValue(
    /** "idle", "running", "success" or "failure". */
    val state: String,
    /** A PlaylistCopyStage while running. */
    val stage: String?,
    val completed: Int,
    val total: Int,
    /** After "success": the playlist made or added to. */
    val playlistId: String?,
    val name: String?,
    val added: Int,
    val failed: List<CopyFailureRow>,
)

@Serializable
data class Release(val version: String, val url: String)

@Serializable
data class UpdateValue(val available: Release?)

@Serializable
data class StorageValue(
    val dataFolder: String,
    val pictureBytes: Long,
    val pictureLimit: Long,
    val downloadBytes: Long,
    val freeBytes: Long,
)

// Answers.

@Serializable
data class SpotifyList(val id: String, val name: String, val owner: String?, val songs: Int?, val picture: String?)

@Serializable
data class SpotifyListsAnswer(val playlists: List<SpotifyList>)

@Serializable
data class AddressAnswer(val url: String)

@Serializable
data class NameAnswer(val name: String)

@Serializable
data class UpdateAnswer(
    /** "newer", "up_to_date" or "failed". */
    val result: String,
    val release: Release?,
)

@Serializable
data class Language(val code: String, val name: String)

@Serializable
data class LanguagesAnswer(val languages: List<Language>)

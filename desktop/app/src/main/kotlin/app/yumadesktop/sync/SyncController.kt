/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.sync

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.platform.Log
import app.yumadesktop.youtube.AccountState
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** A playlist of the account, for choosing which ones are synced. */
data class SyncPlaylist(
    val browseId: String,
    val name: String,
)

/**
 * Runs the library sync (task 4.4): after signing in or switching accounts, and when asked
 * ("Sync now"). One sync at a time; a new one replaces the running one.
 */
class SyncController(
    private val session: YouTubeSession,
    private val sync: YtmSync,
    private val database: MusicDatabase,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {
    sealed interface State {
        data object Idle : State

        /** [part] is null while the sync is getting ready. */
        data class Running(
            val part: SyncPart?,
        ) : State

        data class Done(
            val summary: SyncSummary,
        ) : State

        data object Failed : State
    }

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var job: Job? = null
    private val mutableState = MutableStateFlow<State>(State.Idle)

    val state: StateFlow<State> = mutableState.asStateFlow()

    /** The saved playlists of the account in use, as the last sync found them. */
    val playlists: Flow<List<SyncPlaylist>>
        get() =
            database.playlistsByCreateDateAsc().map { all ->
                all
                    .mapNotNull { saved -> saved.playlist.browseId?.let { SyncPlaylist(it, saved.playlist.name) } }
                    .sortedBy { it.name.lowercase() }
            }

    /** "Sync now", and after every sign-in or account switch. Does nothing with sync switched off. */
    @Synchronized
    fun syncNow() {
        val previous = job
        job =
            scope.launch {
                previous?.cancelAndJoin()
                run()
            }
    }

    /** Stops a running sync; what it already saved stays. */
    @Synchronized
    fun stop() {
        val previous = job
        job =
            scope.launch {
                previous?.cancelAndJoin()
                mutableState.value = State.Idle
            }
    }

    /** Another account (or none) is in use now. */
    fun accountChanged() = syncNow()

    /** The "Auto sync with account" switch of one account. */
    fun setEnabled(
        accountId: String,
        enabled: Boolean,
    ) {
        scope.launch {
            runCatching { session.setSync(accountId, enabled) }
                .onSuccess { if (enabled) syncNow() else stop() }
                .onFailure { Log.w(TAG, "The sync switch was not saved", it) }
        }
    }

    /** Which playlists have their songs synced; empty means all. Syncs right after. */
    fun choosePlaylists(
        accountId: String,
        browseIds: Set<String>,
    ) {
        scope.launch {
            runCatching { session.setSelectedPlaylists(accountId, browseIds) }
                .onSuccess { syncNow() }
                .onFailure { Log.w(TAG, "The playlist choice was not saved", it) }
        }
    }

    /** At app exit: stops, waiting briefly for a change that is being written. */
    override fun close() {
        val running = synchronized(this) { job }
        scope.cancel()
        runBlocking { withTimeoutOrNull(CLOSE_WAIT_MS) { running?.join() } }
    }

    private suspend fun run() {
        try {
            session.prepare()
            val changes = session.accountChanges
            val account = session.savedAccounts.value.firstOrNull { it.isActive }
            if (account == null || !account.ytmSync) {
                mutableState.value = State.Idle
                return
            }
            mutableState.value = State.Running(null)
            val target =
                SyncTarget(account.id, account.selectedPlaylists) {
                    session.accountChanges == changes &&
                        (session.accountState.value as? AccountState.SignedIn)?.id == account.id
                }
            val summary = sync.sync(target) { mutableState.value = State.Running(it) }
            mutableState.value = State.Done(summary)
        } catch (error: CancellationException) {
            throw error
        } catch (error: AccountChangedException) {
            mutableState.value = State.Idle
        } catch (error: Exception) {
            Log.w(TAG, "The sync stopped: ${error.javaClass.simpleName}")
            mutableState.value = State.Failed
        }
    }

    private companion object {
        const val TAG = "sync"
        const val CLOSE_WAIT_MS = 2_000L
    }
}

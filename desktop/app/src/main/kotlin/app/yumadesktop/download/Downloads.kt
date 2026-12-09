/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.download

import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.library.LikesController
import app.yumadesktop.settings.DownloadLikedSongsKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.player.Track
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What a song row shows about the song's download. */
sealed interface DownloadMark {
    data object Done : DownloadMark

    data object Waiting : DownloadMark

    data class Running(
        /** Null until the song's size is known. */
        val percent: Int?,
    ) : DownloadMark

    data object Paused : DownloadMark

    data object Failed : DownloadMark
}

private fun DownloadItem.mark(): DownloadMark =
    when (status) {
        DownloadStatus.QUEUED -> DownloadMark.Waiting
        DownloadStatus.PAUSED -> DownloadMark.Paused
        DownloadStatus.FAILED -> DownloadMark.Failed
        DownloadStatus.RUNNING ->
            DownloadMark.Running(total?.takeIf { it > 0 }?.let { (bytes * 100 / it).toInt().coerceIn(0, 100) })
    }

/** What the screens see of downloading: which songs have which mark, and the actions. */
class Downloads(
    private val store: DownloadStore,
    private val engine: DownloadEngine,
    private val notices: Notices? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val covers: SavedCovers? = null,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    /** Ids of the downloaded songs. Only read while something shows them. */
    val done: StateFlow<Set<String>> =
        store.downloadedIds.stateIn(scope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), emptySet())

    /** The songs still being fetched, by id. */
    val waiting: StateFlow<Map<String, DownloadItem>> =
        engine.state
            .map { state -> state.items.associateBy { it.track.id } }
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), emptyMap())

    /** The queue in order, and why it stopped. */
    val queue: StateFlow<DownloadQueueState> = engine.state

    init {
        // A stop the user did not ask for is said once.
        scope.launch {
            engine.state
                .map { it.stopped }
                .distinctUntilChanged()
                .onEach { reason ->
                    if (reason != null && reason != QueueStop.BY_USER) notices?.show(Notice.DownloadsStopped(reason))
                }.collect()
        }
    }

    fun mark(songId: String): Flow<DownloadMark?> =
        combine(done, waiting) { done, waiting -> markOf(songId, done, waiting) }.distinctUntilChanged()

    fun markNow(songId: String): DownloadMark? = markOf(songId, done.value, waiting.value)

    private fun markOf(
        songId: String,
        done: Set<String>,
        waiting: Map<String, DownloadItem>,
    ): DownloadMark? = waiting[songId]?.mark() ?: DownloadMark.Done.takeIf { songId in done }

    /** Keeps these songs on this computer; ones already here or waiting are left as they are. */
    fun download(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        engine.download(tracks)
        // A stopped queue takes the songs but will not start them: say why instead.
        val stopped = engine.state.value.stopped
        notices?.show(if (stopped == null) Notice.AddedToDownloads else Notice.DownloadsStopped(stopped))
    }

    /** "Download songs I like" (task 9.8): off unless switched on in Settings. */
    fun followLikes(
        likes: LikesController,
        settings: SettingsStore,
    ) {
        likes.onLiked = { track -> if (settings.get(DownloadLikedSongsKey) == true) download(listOf(track)) }
    }

    /** Removes downloads and waiting entries. The songs stay in the library. */
    fun remove(songIds: Collection<String>) {
        if (songIds.isNotEmpty()) engine.cancel(songIds)
    }

    /** Removes every download and waiting song. The library stays as it is. */
    suspend fun removeAll() {
        engine.cancelAll().join()
        covers?.clear()
    }

    suspend fun usedBytes(): Long = store.usedBytes()

    suspend fun freeBytes(): Long = store.freeBytes()

    fun pause(songIds: Collection<String>) = engine.pause(songIds)

    fun resume(songIds: Collection<String>) = engine.resume(songIds)

    fun pauseAll() = engine.pauseAll()

    fun resumeAll() = engine.resumeAll()

    override fun close() = scope.cancel()

    private companion object {
        const val STOP_AFTER_MS = 5_000L
    }
}

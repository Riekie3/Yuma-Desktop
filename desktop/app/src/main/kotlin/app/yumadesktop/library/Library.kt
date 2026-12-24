/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.library

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.notice.Notices
import app.yumadesktop.settings.HideExplicitKey
import app.yumadesktop.settings.HideVideoKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.sync.YtmWriteBack
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Everything the screens do with the saved music. One per app; the screens get it from `LocalLibrary`. */
class Library(
    val database: MusicDatabase,
    val settings: SettingsStore,
    val notices: Notices? = null,
    private val jobs: LibraryJobs = LibraryJobs(notices),
    writeBack: YtmWriteBack? = null,
) : AutoCloseable {
    private val filters: Flow<ContentFilter> =
        combine(
            settings.data.map { (it[HideExplicitKey] == true) to (it[HideVideoKey] == true) }.distinctUntilChanged(),
            database.blockedArtistIds(),
            database.blockedArtistNames(),
        ) { (hideExplicit, hideVideo), ids, names ->
            ContentFilter(
                hideExplicit = hideExplicit,
                hideVideo = hideVideo,
                blockedArtistIds = ids.toSet(),
                blockedArtistNames = names.map(::artistNameKey).filter { it.isNotBlank() }.toSet(),
            )
        }.distinctUntilChanged()

    /** What to leave out of lists. Null until it has been read, so nothing unwanted flashes by. */
    val contentFilter: StateFlow<ContentFilter?> = filters.stateIn(jobs.scope, SharingStarted.Lazily, null)

    /** The same, read now. */
    suspend fun currentFilter(): ContentFilter = filters.first()

    val likes: LikesController = LikesController(database, jobs, writeBack) { dislikes.forget(it) }
    val dislikes: DislikesController = DislikesController(database, settings, jobs, writeBack, notices) { likes.like(it) }
    val bookmarks = BookmarkController(database, jobs, writeBack)
    val history = HistoryController(database, jobs, contentFilter.filterNotNull())
    val playlists = PlaylistController(database, jobs, notices, writeBack)
    val browse = BrowseController(database, contentFilter.filterNotNull())
    val artistBlocks = ArtistBlockController(database, jobs, notices)
    val tags = TagController(database, jobs)
    val speedDial = SpeedDialController(database, settings, jobs, contentFilter.filterNotNull(), notices)

    override fun close() = jobs.close()
}

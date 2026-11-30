/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.library

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.notice.Notices
import app.yumadesktop.settings.SettingsStore

/** Everything the screens do with the saved music. One per app; the screens get it from `LocalLibrary`. */
class Library(
    val database: MusicDatabase,
    val settings: SettingsStore,
    val notices: Notices? = null,
    private val jobs: LibraryJobs = LibraryJobs(notices),
) : AutoCloseable {
    val likes = LikesController(database, jobs)
    val history = HistoryController(database, jobs)
    val playlists = PlaylistController(database, jobs, notices)
    val browse = BrowseController(database)

    override fun close() = jobs.close()
}

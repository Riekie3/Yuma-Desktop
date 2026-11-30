/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.library

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.data.db.entities.EventWithSong
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** What the History screen shows and changes. Plays are recorded by [app.yumadesktop.history.HistoryRecorder]. */
class HistoryController(
    private val database: MusicDatabase,
    private val jobs: LibraryJobs,
    private val filters: Flow<ContentFilter>,
    private val limit: Int = 500,
) {
    /** The newest plays first, without what the user hides. */
    val events: Flow<List<EventWithSong>>
        get() =
            database.recentEvents(limit).combine(filters) { events, filter -> events.filter { filter.allows(it.song) } }

    fun remove(eventId: Long): Job =
        jobs.launch("remove a play from the history") { database.deleteEventsByIds(listOf(eventId)) }

    /** Forgets every play. Liked songs, playlists and play-time totals stay. */
    fun clear(): Job = jobs.launch("clear the history") { database.clearListenHistory() }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.history

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.data.db.entities.Event
import app.yumadesktop.library.toMediaMetadata
import app.yumadesktop.platform.Log
import app.yumadesktop.player.Track
import app.yumadesktop.settings.HistoryDurationKey
import app.yumadesktop.settings.PauseListenHistoryKey
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.LocalDateTime

/** Seconds a song must play to count, and the range Android allows. */
private const val DefaultSeconds = 30
private val AllowedSeconds = 5..60

val SettingsStore.historySettings: Flow<HistorySettings>
    get() =
        data
            .map { saved ->
                HistorySettings(
                    paused = saved[PauseListenHistoryKey] ?: false,
                    afterMs = (saved[HistoryDurationKey] ?: DefaultSeconds).coerceIn(AllowedSeconds) * 1000L,
                )
            }.distinctUntilChanged()

/** Plays kept in the music database, as on Android. */
class DatabaseHistoryStore(
    private val database: MusicDatabase,
) : HistoryStore {
    override suspend fun add(
        track: Track,
        playedMs: Long,
    ): Long? =
        database
            .withTransaction {
                if (getSongById(track.id) == null) insert(track.toMediaMetadata())
                insert(Event(songId = track.id, timestamp = LocalDateTime.now(), playTime = playedMs)).takeIf { it > 0 }
            }.also { Log.i("history", "${track.id}: saved to the history after ${playedMs / 1000} s") }

    override suspend fun finish(
        eventId: Long,
        songId: String,
        playedMs: Long,
    ) {
        database.withTransaction {
            updateEventPlayTime(eventId, playedMs)
            incrementTotalPlayTime(songId, playedMs)
        }
        Log.i("history", "$songId: play ended after ${playedMs / 1000} s")
    }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.download

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.data.db.entities.LyricsEntity
import app.yumadesktop.library.toTrack
import app.yumadesktop.platform.Log
import app.yumadesktop.player.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Gets what a downloaded song needs besides its sound: the cover and the lyrics (task 9.7). One
 * song at a time and apart from the download queue, which it must not slow down.
 */
class DownloadExtras(
    private val database: MusicDatabase,
    private val covers: SavedCovers,
    /** Finds the lyrics and saves them when there are any. */
    private val lyrics: suspend (Track) -> Unit,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val oneAtATime = Mutex()

    fun fetch(track: Track): Job = scope.launch { oneAtATime.withLock { get(track) } }

    /**
     * At start: fills in what is missing (the app was closed before it was fetched) and removes
     * covers nobody needs any more. Quietly does nothing without the internet.
     */
    fun catchUp(waiting: List<Track> = emptyList()): Job =
        scope.launch {
            val downloaded = database.downloadedSongsByDate().first().map { it.toTrack() }
            covers.keepOnly((downloaded + waiting).mapNotNull { it.thumbnailUrl })
            for (track in downloaded) {
                val hasCover = track.thumbnailUrl.isNullOrBlank() || covers.fileFor(track.thumbnailUrl) != null
                if (!hasCover || database.getLyricsById(track.id) == null) oneAtATime.withLock { get(track) }
            }
        }

    private suspend fun get(track: Track) {
        try {
            // The address the library has for the song may differ from the one it was found with.
            val urls =
                listOfNotNull(track.thumbnailUrl, database.getSongById(track.id)?.song?.thumbnailUrl)
                    .filter { it.isNotBlank() }
                    .distinct()
            var online = true
            for (url in urls) online = covers.save(url) && online
            // Without the internet, asking for lyrics would only record that there are none.
            if (!online || database.getLyricsById(track.id) != null) return
            lyrics(track)
            if (database.getLyricsById(track.id) == null) {
                database.replaceLyrics(track.id, LyricsEntity.LYRICS_NOT_FOUND, LyricsEntity.Source.REMOTE.value)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("download", "${track.id}: cover or lyrics could not be saved: ${error.javaClass.simpleName}")
        }
    }

    override fun close() = scope.cancel()
}

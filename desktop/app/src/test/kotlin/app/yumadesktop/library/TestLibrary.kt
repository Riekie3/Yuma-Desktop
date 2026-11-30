/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.library

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.player.Track
import app.yumadesktop.player.TrackArtist
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.runBlocking
import java.io.File

/** A real library (database and settings) in a test's temporary folder; [close] it, then open again. */
class TestLibrary(
    private val folder: File,
) : AutoCloseable {
    val settings = SettingsStore(File(folder, "settings.preferences_pb"))
    val database = MusicDatabase.open(File(folder, "db"))
    val library = Library(database, settings)

    override fun close() {
        library.close()
        database.close()
        runBlocking { settings.close() }
    }
}

/** A song with real-looking artists, as search gives it. */
fun savedTrack(
    id: String,
    title: String = "Song $id",
    artist: String = "Artist $id",
    artistId: String? = "UC$artist",
    albumId: String? = null,
    explicit: Boolean = false,
    video: Boolean = false,
) = Track(
    id = id,
    title = title,
    artists = artist,
    durationSeconds = 200,
    explicit = explicit,
    artistList = listOf(TrackArtist(artistId, artist)),
    albumId = albumId,
    albumName = albumId?.let { "Album $it" },
    isVideo = video,
)

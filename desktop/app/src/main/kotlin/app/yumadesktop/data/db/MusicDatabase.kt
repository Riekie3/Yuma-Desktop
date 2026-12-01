/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from database/src/main/kotlin/moe/rukamori/archivetune/db/MusicDatabase.kt @ 525b6cf
 * Kept: the table list, views, version, type converters, DAO delegation, the PRAGMA settings and
 * the clean-up on open. Changed for the desktop (Room with the bundled SQLite driver, no Android):
 * no Android Context, executors or SupportSQLite; the database opens from a file path; no
 * migrations from versions before 39 yet (see DECISIONS.md, 3.1); never wipes the file.
 */

package app.yumadesktop.data.db

import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.yumadesktop.data.db.entities.AlbumArtistMap
import app.yumadesktop.data.db.entities.AlbumEntity
import app.yumadesktop.data.db.entities.ArtistEntity
import app.yumadesktop.data.db.entities.Event
import app.yumadesktop.data.db.entities.FormatEntity
import app.yumadesktop.data.db.entities.LibraryTopMixEntity
import app.yumadesktop.data.db.entities.LibraryTopMixSongMap
import app.yumadesktop.data.db.entities.LyricsEntity
import app.yumadesktop.data.db.entities.PlayCountEntity
import app.yumadesktop.data.db.entities.PlaylistEntity
import app.yumadesktop.data.db.entities.PlaylistSongMap
import app.yumadesktop.data.db.entities.PlaylistSongMapPreview
import app.yumadesktop.data.db.entities.PlaylistTagMap
import app.yumadesktop.data.db.entities.RelatedSongMap
import app.yumadesktop.data.db.entities.SearchHistory
import app.yumadesktop.data.db.entities.SetVideoIdEntity
import app.yumadesktop.data.db.entities.SongAlbumMap
import app.yumadesktop.data.db.entities.SongArtistMap
import app.yumadesktop.data.db.entities.SongEntity
import app.yumadesktop.data.db.entities.SortedSongAlbumMap
import app.yumadesktop.data.db.entities.SortedSongArtistMap
import app.yumadesktop.data.db.entities.SpotifyMatchEntity
import app.yumadesktop.data.db.entities.TagEntity
import app.yumadesktop.data.db.entities.TrackAnalysisEntity
import app.yumadesktop.data.models.MediaMetadata
import app.yumadesktop.data.models.toMediaMetadata
import app.yumadesktop.platform.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.AlbumPage
import java.io.File

private const val TAG = "database"

/** Must stay equal to upstream's `CURRENT_VERSION`, so Android backups open as they are (task 4.7). */
const val DATABASE_VERSION = 39

class MusicDatabase(
    private val delegate: InternalDatabase,
) : LyricsDao by delegate.lyricsDao,
    TagDao by delegate.tagDao,
    SpotifyDao by delegate.spotifyDao,
    SearchDao by delegate.searchDao,
    HistoryDao by delegate.historyDao,
    ArtistDao by delegate.artistDao,
    AlbumDao by delegate.albumDao,
    PlaylistDao by delegate.playlistDao,
    SongDao by delegate.songDao,
    TrackAnalysisDao by delegate.trackAnalysisDao(),
    AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // YUMA-DESKTOP: read at the first question, not at once, so that making this object does
    // not open the file while the window is being built.
    private val blockedArtistIdsCache =
        delegate.artistDao.blockedArtistIds().stateIn(scope, SharingStarted.Lazily, null)

    override suspend fun getBlockedArtistIds(): List<String> = blockedArtistIdsCache.filterNotNull().first()

    private val blockedArtistNamesCache =
        delegate.artistDao.blockedArtistNames().stateIn(scope, SharingStarted.Lazily, null)

    override suspend fun getBlockedArtistNames(): List<String> = blockedArtistNamesCache.filterNotNull().first()

    fun getBlockedArtistIdsCached(): Set<String> = blockedArtistIdsCache.value?.toSet().orEmpty()

    fun getBlockedArtistNamesCached(): Set<String> =
        blockedArtistNamesCache.value?.map { it.trim().lowercase() }?.filter { it.isNotBlank() }?.toSet().orEmpty()

    fun trackAnalysisDao(): TrackAnalysisDao = delegate.trackAnalysisDao()

    /**
     * Runs [block] in one write transaction: everything in it is saved, or nothing if it throws.
     * Use the suspend DAO functions inside; the blocking ones do not join the transaction.
     */
    suspend fun <R> withTransaction(block: suspend MusicDatabase.() -> R): R =
        delegate.useWriterConnection { connection ->
            connection.immediateTransaction { block(this@MusicDatabase) }
        }

    /**
     * Saves a song with its artists, unless it is already there (upstream's `insert(MediaMetadata)`).
     * [change] can adjust the song row before it is written.
     */
    suspend fun insert(
        mediaMetadata: MediaMetadata,
        change: (SongEntity) -> SongEntity = { it },
    ) {
        withTransaction {
            if (insert(change(mediaMetadata.toSongEntity())) == -1L) return@withTransaction

            if (mediaMetadata.setVideoId != null) {
                insert(SetVideoIdEntity(videoId = mediaMetadata.id, setVideoId = mediaMetadata.setVideoId))
            }

            if (!mediaMetadata.spotifyTrackId.isNullOrBlank()) {
                insert(
                    SpotifyMatchEntity(
                        spotifyId = mediaMetadata.spotifyTrackId,
                        youtubeId = mediaMetadata.id,
                        title = mediaMetadata.title,
                        artist = mediaMetadata.artists.joinToString { it.name },
                        matchScore = 1.0,
                    ),
                )
            }

            mediaMetadata.artists.forEachIndexed { index, artist ->
                val artistId = artist.id ?: artistByName(artist.name)?.id ?: ArtistEntity.generateArtistId()
                insert(ArtistEntity(id = artistId, name = artist.name, channelId = artist.id))
                insert(SongArtistMap(songId = mediaMetadata.id, artistId = artistId, position = index))
            }
        }
    }

    /**
     * Saves an album with its songs and artists, unless the album is already there (upstream's
     * `insert(AlbumPage)`). Songs that were here already learn which album they are on.
     */
    suspend fun insert(albumPage: AlbumPage) {
        withTransaction {
            val album = albumPage.album
            val added =
                insert(
                    AlbumEntity(
                        id = album.browseId,
                        playlistId = album.playlistId,
                        title = album.title,
                        year = album.year,
                        thumbnailUrl = album.thumbnail,
                        songCount = albumPage.songs.size,
                        duration = albumPage.songs.sumOf { it.duration ?: 0 },
                        explicit = album.explicit || albumPage.songs.any { it.explicit },
                    ),
                )
            if (added == -1L) return@withTransaction
            albumPage.songs.map(SongItem::toMediaMetadata).forEachIndexed { index, song ->
                insert(song)
                getSongById(song.id)?.song?.let { saved ->
                    if (saved.albumId == null) update(saved.copy(albumId = album.browseId, albumName = album.title))
                }
                upsert(SongAlbumMap(songId = song.id, albumId = album.browseId, index = index))
            }
            album.artists?.forEachIndexed { index, artist ->
                val artistId = artist.id ?: artistByName(artist.name)?.id ?: ArtistEntity.generateArtistId()
                insert(ArtistEntity(id = artistId, name = artist.name))
                insert(AlbumArtistMap(albumId = album.browseId, artistId = artistId, order = index))
            }
        }
    }

    /** Writes everything from the write-ahead log into the main file (before copying it, task 4.7). */
    suspend fun checkpoint() {
        delegate.useWriterConnection { connection ->
            connection.usePrepared("PRAGMA wal_checkpoint(FULL)") { it.step() }
        }
    }

    override fun close() {
        scope.cancel()
        delegate.close()
    }

    companion object {
        /** Same file name as upstream (`InternalDatabase.DB_NAME`). */
        const val DB_NAME = "song.db"

        /** Opens (or creates) the database in [folder]. Opening is lazy: the file is read on first use. */
        fun open(folder: File): MusicDatabase {
            folder.mkdirs()
            val queries = QueryDispatcher()
            val database =
                Room
                    .databaseBuilder<InternalDatabase>(name = File(folder, DB_NAME).absolutePath)
                    // YUMA-DESKTOP: connections close only between queries.
                    .setDriver(queries.guard(BundledSQLiteDriver()))
                    .setQueryCoroutineContext(queries)
                    .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                    .addCallback(DatabaseCallback())
                    .build()
            return MusicDatabase(database)
        }
    }
}

@Database(
    entities = [
        SongEntity::class,
        ArtistEntity::class,
        AlbumEntity::class,
        PlaylistEntity::class,
        SongArtistMap::class,
        SongAlbumMap::class,
        AlbumArtistMap::class,
        PlaylistSongMap::class,
        SearchHistory::class,
        FormatEntity::class,
        LyricsEntity::class,
        Event::class,
        RelatedSongMap::class,
        SetVideoIdEntity::class,
        PlayCountEntity::class,
        TagEntity::class,
        PlaylistTagMap::class,
        LibraryTopMixEntity::class,
        LibraryTopMixSongMap::class,
        SpotifyMatchEntity::class,
        TrackAnalysisEntity::class,
    ],
    views = [
        SortedSongArtistMap::class,
        SortedSongAlbumMap::class,
        PlaylistSongMapPreview::class,
    ],
    version = DATABASE_VERSION,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class InternalDatabase : RoomDatabase() {
    abstract val lyricsDao: LyricsDao
    abstract val tagDao: TagDao
    abstract val spotifyDao: SpotifyDao
    abstract val searchDao: SearchDao
    abstract val historyDao: HistoryDao
    abstract val artistDao: ArtistDao
    abstract val albumDao: AlbumDao
    abstract val playlistDao: PlaylistDao
    abstract val songDao: SongDao

    abstract fun trackAnalysisDao(): TrackAnalysisDao
}

private class DatabaseCallback : RoomDatabase.Callback() {
    override fun onOpen(connection: SQLiteConnection) {
        try {
            connection.execSQL("PRAGMA busy_timeout = 60000")
            connection.execSQL("PRAGMA cache_size = -16000")
            connection.execSQL("PRAGMA wal_autocheckpoint = 1000")
            connection.execSQL("PRAGMA synchronous = NORMAL")
            connection.execSQL("PRAGMA temp_store = MEMORY")
            connection.execSQL("PRAGMA mmap_size = 268435456")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to set PRAGMA settings", e)
        }
        cleanupDuplicatePlaylistsOnOpen(connection)
        ensurePlaylistBrowseIdIndex(connection)
    }

    private fun cleanupDuplicatePlaylistsOnOpen(connection: SQLiteConnection) {
        // Of playlists that share a browseId, keep the one with the most songs (then the oldest).
        val duplicate =
            """
            SELECT p1.id FROM playlist p1
            WHERE p1.browseId IS NOT NULL
            AND EXISTS (
                SELECT 1 FROM playlist p2
                WHERE p2.browseId = p1.browseId
                AND p2.id != p1.id
                AND (
                    (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = p2.id) >
                    (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = p1.id)
                    OR (
                        (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = p2.id) =
                        (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = p1.id)
                        AND p2.rowid < p1.rowid
                    )
                )
            )
            """
        try {
            connection.execSQL("DELETE FROM playlist_song_map WHERE playlistId IN ($duplicate)")
            connection.execSQL("DELETE FROM playlist WHERE id IN ($duplicate)")
        } catch (e: Exception) {
            Log.w(TAG, "Duplicate playlist cleanup skipped", e)
        }
    }

    private fun ensurePlaylistBrowseIdIndex(connection: SQLiteConnection) {
        try {
            connection.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS index_playlist_browseId ON playlist (browseId) WHERE browseId IS NOT NULL",
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to create browseId index", e)
        }
    }
}

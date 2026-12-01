/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/playlistcopy/PlaylistCopyWriter.kt
 * @ 525b6cf (`createPersonal`, `createYouTube`, `appendPersonal`, `appendYouTube`,
 * `tracksToAdd`). Left out: Spotify placeholder songs and the "editable copy" that follows the
 * Spotify playlist (SpotifyCopySync), which the desktop does not have.
 */
package app.yumadesktop.playlistcopy

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.data.db.entities.PlaylistEntity
import app.yumadesktop.data.db.entities.PlaylistSongMap
import app.yumadesktop.library.toMediaMetadata
import app.yumadesktop.platform.Log
import app.yumadesktop.player.Track
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.innertube.YouTube
import java.time.LocalDateTime

/** Where the signed-in account's playlists are made and filled. [InnerTubePlaylists] asks YouTube Music. */
interface YouTubePlaylists {
    /** Makes an empty playlist and returns its id. */
    suspend fun create(name: String): String

    /** Adds [songIds] at the end. Returns the id of each new entry, in order (null where not given). */
    suspend fun add(
        playlistId: String,
        songIds: List<String>,
    ): List<String?>

    suspend fun delete(playlistId: String)
}

class InnerTubePlaylists(
    private val session: YouTubeSession,
) : YouTubePlaylists {
    override suspend fun create(name: String): String {
        session.prepare()
        return YouTube.createPlaylist(name).getOrThrow()
    }

    override suspend fun add(
        playlistId: String,
        songIds: List<String>,
    ): List<String?> {
        session.prepare()
        return YouTube.addSongsToPlaylist(playlistId, songIds).getOrThrow()
    }

    override suspend fun delete(playlistId: String) {
        session.prepare()
        YouTube.deletePlaylist(playlistId).getOrThrow()
    }
}

/** The playlist a copy wrote to and how many songs it added. */
data class PlaylistWrite(
    val playlistId: String,
    val added: Int,
)

/** [tracks] without the ones already in [existingSongIds], and without repeats. */
fun tracksToAdd(
    existingSongIds: Set<String>,
    tracks: List<Track>,
): List<Track> {
    val seen = existingSongIds.toMutableSet()
    return tracks.filter { seen.add(it.id) }
}

/** Saves copied songs as playlists in the library, and in the account for YouTube Music playlists. */
class PlaylistCopyWriter(
    private val database: MusicDatabase,
    private val youTube: YouTubePlaylists?,
) {
    /** A new playlist on this computer only. */
    suspend fun createLocal(
        name: String,
        thumbnailUrl: String?,
        tracks: List<Track>,
    ): PlaylistWrite =
        withContext(Dispatchers.IO) {
            val songs = tracksToAdd(emptySet(), tracks)
            val entity = newEntity(name, browseId = null, thumbnailUrl, songs.size)
            database.withTransaction {
                insert(entity)
                insertSongs(entity.id, songs, 0)
            }
            PlaylistWrite(entity.id, songs.size)
        }

    /**
     * A new playlist in the account, then saved here with the entry ids YouTube gave. When
     * anything fails the half-made playlist is deleted from the account again.
     */
    suspend fun createYouTube(
        name: String,
        thumbnailUrl: String?,
        tracks: List<Track>,
    ): PlaylistWrite =
        withContext(Dispatchers.IO) {
            val remote = checkNotNull(youTube) { "Not signed in to YouTube Music" }
            val songs = tracksToAdd(emptySet(), tracks)
            val browseId = remote.create(name)
            try {
                val entryIds = remote.add(browseId, songs.map { it.id })
                val entity = newEntity(name, browseId, thumbnailUrl, songs.size)
                database.withTransaction {
                    insert(entity)
                    insertSongs(entity.id, songs, 0, entryIds)
                }
                PlaylistWrite(entity.id, songs.size)
            } catch (error: Throwable) {
                withContext(NonCancellable) {
                    runCatching { remote.delete(browseId) }
                        .onFailure { Log.w("playlistcopy", "Could not delete the incomplete playlist: ${it.javaClass.simpleName}") }
                }
                throw error
            }
        }

    /** Adds the songs not yet in a playlist made before. A YouTube Music playlist gets them in the account first. */
    suspend fun append(
        playlistId: String,
        tracks: List<Track>,
    ): PlaylistWrite =
        withContext(Dispatchers.IO) {
            val playlist = database.getPlaylistById(playlistId)?.playlist ?: error("The playlist to copy into no longer exists")
            val missing = tracksToAdd(database.playlistSongIds(playlistId).toSet(), tracks)
            if (missing.isEmpty()) return@withContext PlaylistWrite(playlistId, 0)
            val browseId = playlist.browseId
            val entryIds =
                if (browseId != null) {
                    checkNotNull(youTube) { "Not signed in to YouTube Music" }.add(browseId, missing.map { it.id })
                } else {
                    emptyList()
                }
            database.withTransaction {
                val start = (maxPlaylistSongPosition(playlistId) ?: -1) + 1
                insertSongs(playlistId, missing, start, entryIds)
                getPlaylistById(playlistId)?.playlist?.let { update(it.copy(lastUpdateTime = LocalDateTime.now())) }
            }
            PlaylistWrite(playlistId, missing.size)
        }

    private fun newEntity(
        name: String,
        browseId: String?,
        thumbnailUrl: String?,
        songCount: Int,
    ) = PlaylistEntity(
        name = name,
        browseId = browseId,
        isEditable = true,
        thumbnailUrl = thumbnailUrl,
        bookmarkedAt = LocalDateTime.now(),
        lastUpdateTime = LocalDateTime.now(),
        remoteSongCount = songCount,
    )

    /** Must run inside a transaction. */
    private suspend fun MusicDatabase.insertSongs(
        playlistId: String,
        tracks: List<Track>,
        firstPosition: Int,
        entryIds: List<String?> = emptyList(),
    ) {
        tracks.forEachIndexed { index, track ->
            if (getSongById(track.id) == null) insert(track.toMediaMetadata())
            insert(
                PlaylistSongMap(
                    playlistId = playlistId,
                    songId = track.id,
                    position = firstPosition + index,
                    setVideoId = entryIds.getOrNull(index),
                ),
            )
        }
    }
}

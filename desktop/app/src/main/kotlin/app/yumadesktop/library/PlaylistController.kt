/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 *
 * The playlist rules follow upstream @ 525b6cf (CreatePlaylistDialog.kt, LocalPlaylistViewModel.kt
 * and LocalPlaylistWiring.kt), without the parts that sync with YouTube (task 4.5).
 */
package app.yumadesktop.library

import app.yumadesktop.data.constants.PlaylistSortType
import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.data.db.entities.Playlist
import app.yumadesktop.data.db.entities.PlaylistEntity
import app.yumadesktop.data.db.entities.PlaylistSong
import app.yumadesktop.data.db.entities.PlaylistSongMap
import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.player.Track
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import java.time.LocalDateTime

/** Playlists made on this computer. */
class PlaylistController(
    private val database: MusicDatabase,
    private val jobs: LibraryJobs,
    private val notices: Notices? = null,
) {
    fun all(
        sortType: PlaylistSortType = PlaylistSortType.CREATE_DATE,
        descending: Boolean = true,
    ): Flow<List<Playlist>> = flow { emitAll(database.playlists(sortType, descending)) }

    /** The playlists songs can be added to, newest first. */
    val editable: Flow<List<Playlist>>
        get() = database.editablePlaylistsByCreateDateAsc()

    fun playlist(id: String): Flow<Playlist?> = database.playlist(id)

    /** The songs of a playlist, in its order. */
    fun songs(id: String): Flow<List<PlaylistSong>> = database.playlistSongs(id)

    /** Makes a playlist called [name] holding [tracks]. Does nothing when the name is blank. */
    fun create(
        name: String,
        tracks: List<Track> = emptyList(),
    ): Job =
        jobs.launch("create a playlist") {
            val title = name.trim()
            if (title.isEmpty()) return@launch
            val playlist = PlaylistEntity(name = title, bookmarkedAt = LocalDateTime.now(), isEditable = true)
            database.withTransaction {
                insert(playlist)
                tracks.distinctBy { it.id }.forEachIndexed { position, track -> append(playlist.id, track, position) }
            }
            if (tracks.isNotEmpty()) notices?.show(Notice.AddedToPlaylist(title))
        }

    fun rename(
        id: String,
        name: String,
    ): Job =
        jobs.launch("rename a playlist") {
            val title = name.trim()
            if (title.isEmpty()) return@launch
            database.withTransaction {
                val current = getPlaylistById(id)?.playlist ?: return@withTransaction
                update(current.copy(name = title, lastUpdateTime = LocalDateTime.now()))
            }
        }

    /** Deletes the playlist; its songs stay in the library. */
    fun delete(id: String): Job =
        jobs.launch("delete a playlist") {
            database.withTransaction {
                val current = getPlaylistById(id)?.playlist ?: return@withTransaction
                removeAllPlaylistTags(id)
                delete(current)
            }
        }

    /** Adds a song at the end. A song that is already there is not added twice; a message says so. */
    fun add(
        id: String,
        track: Track,
    ): Job =
        jobs.launch("add a song to a playlist") {
            val notice =
                database.withTransaction {
                    val playlist = getPlaylistById(id)?.playlist ?: return@withTransaction null
                    if (checkInPlaylist(id, track.id) > 0) return@withTransaction Notice.AlreadyInPlaylist(playlist.name)
                    append(id, track, (maxPlaylistSongPosition(id) ?: -1) + 1)
                    update(playlist.copy(lastUpdateTime = LocalDateTime.now()))
                    Notice.AddedToPlaylist(playlist.name)
                }
            notice?.let { notices?.show(it) }
        }

    fun remove(entry: PlaylistSongMap): Job =
        jobs.launch("remove a song from a playlist") {
            database.withTransaction {
                // To the end first, so the positions stay without gaps.
                move(entry.playlistId, entry.position, Int.MAX_VALUE)
                delete(entry.copy(position = Int.MAX_VALUE))
                getPlaylistById(entry.playlistId)?.playlist?.let { update(it.copy(lastUpdateTime = LocalDateTime.now())) }
            }
        }

    /** Moves the song at position [from] to position [to]; the ones between shift by one. */
    fun move(
        id: String,
        from: Int,
        to: Int,
    ): Job =
        jobs.launch("reorder a playlist") {
            if (from == to) return@launch
            database.withTransaction { move(id, from, to) }
        }

    /** Must run inside a transaction. Saves the song first if it is new. */
    private suspend fun MusicDatabase.append(
        playlistId: String,
        track: Track,
        position: Int,
    ) {
        if (getSongById(track.id) == null) insert(track.toMediaMetadata())
        insert(PlaylistSongMap(playlistId = playlistId, songId = track.id, position = position))
    }
}

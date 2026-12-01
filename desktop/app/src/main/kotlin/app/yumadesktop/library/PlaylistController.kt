/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 *
 * The playlist rules follow upstream @ 525b6cf (CreatePlaylistDialog.kt, LocalPlaylistViewModel.kt
 * and LocalPlaylistWiring.kt). Adding and removing songs also changes a synced playlist on
 * YouTube Music (task 4.5); making, renaming, reordering and deleting stay on this computer.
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
import app.yumadesktop.platform.Log
import app.yumadesktop.player.Track
import app.yumadesktop.sync.YtmWriteBack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import java.time.LocalDateTime

/** The saved playlists: made on this computer, or synced from the account. */
class PlaylistController(
    private val database: MusicDatabase,
    private val jobs: LibraryJobs,
    private val notices: Notices? = null,
    private val writeBack: YtmWriteBack? = null,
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
            val before = database.getPlaylistById(id)?.playlist ?: return@launch
            if (database.checkInPlaylist(id, track.id) > 0) {
                notices?.show(Notice.AlreadyInPlaylist(before.name))
                return@launch
            }
            var entryId: String? = null
            val sent =
                onYouTube(before, track.id) { remote, browseId -> entryId = remote.addToPlaylist(browseId, track.id) }
            if (!sent) return@launch
            val notice =
                database.withTransaction {
                    val playlist = getPlaylistById(id)?.playlist ?: return@withTransaction null
                    if (checkInPlaylist(id, track.id) > 0) return@withTransaction Notice.AlreadyInPlaylist(playlist.name)
                    append(id, track, (maxPlaylistSongPosition(id) ?: -1) + 1, entryId)
                    update(playlist.copy(lastUpdateTime = LocalDateTime.now()))
                    Notice.AddedToPlaylist(playlist.name)
                }
            notice?.let { notices?.show(it) }
        }

    fun remove(entry: PlaylistSongMap): Job =
        jobs.launch("remove a song from a playlist") {
            val before = database.getPlaylistById(entry.playlistId)?.playlist ?: return@launch
            val others =
                database
                    .playlistSongMaps(entry.playlistId, 0)
                    .filter { it.id != entry.id }
                    .mapNotNullTo(HashSet()) { it.setVideoId }
            val sent =
                onYouTube(before, entry.songId) { remote, browseId ->
                    remote.removeFromPlaylist(browseId, entry.songId, entry.setVideoId, others)
                }
            if (!sent) return@launch
            database.withTransaction {
                // Found again: a sync may have written the playlist anew meanwhile.
                val maps = playlistSongMaps(entry.playlistId, 0)
                val current =
                    maps.firstOrNull { it.id == entry.id && it.songId == entry.songId }
                        ?: maps.firstOrNull { it.songId == entry.songId && it.setVideoId == entry.setVideoId }
                        ?: return@withTransaction
                // To the end first, so the positions stay without gaps.
                move(current.playlistId, current.position, Int.MAX_VALUE)
                delete(current.copy(position = Int.MAX_VALUE))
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

    /**
     * For a synced playlist, makes [change] on YouTube Music first. False means YouTube Music
     * did not take it (a message says so), and nothing may change here.
     */
    private suspend fun onYouTube(
        playlist: PlaylistEntity,
        songId: String,
        change: suspend (YtmWriteBack, String) -> Unit,
    ): Boolean {
        val remote = writeBack ?: return true
        if (database.getSongById(songId)?.song?.isLocal == true || !remote.handles(playlist)) return true
        return try {
            change(remote, checkNotNull(playlist.browseId))
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("sync", "A playlist change was not accepted by YouTube Music: ${error.javaClass.simpleName}")
            notices?.show(Notice.PlaylistNotChanged(playlist.name))
            false
        }
    }

    /** Must run inside a transaction. Saves the song first if it is new. */
    private suspend fun MusicDatabase.append(
        playlistId: String,
        track: Track,
        position: Int,
        entryId: String? = null,
    ) {
        if (getSongById(track.id) == null) insert(track.toMediaMetadata())
        insert(PlaylistSongMap(playlistId = playlistId, songId = track.id, position = position, setVideoId = entryId))
    }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 *
 * The playlist rules follow upstream @ 525b6cf (CreatePlaylistDialog.kt, LocalPlaylistViewModel.kt
 * and LocalPlaylistWiring.kt). Adding, removing (task 4.5), renaming and reordering songs also
 * change a synced playlist of the account on YouTube Music (task 5.5); making and deleting
 * playlists stay on this computer.
 */
package app.yumadesktop.library

import app.yumadesktop.data.constants.PlaylistSortType
import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.data.db.entities.Playlist
import app.yumadesktop.data.db.entities.PlaylistEntity
import app.yumadesktop.data.db.entities.PlaylistSong
import app.yumadesktop.data.db.entities.PlaylistSongMap
import app.yumadesktop.data.models.toMediaMetadata
import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.platform.Log
import app.yumadesktop.player.Track
import app.yumadesktop.sync.YtmWriteBack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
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

    /** The library's copy of a YouTube Music playlist, if there is one. */
    fun savedCopy(browseId: String): Flow<Playlist?> = database.playlistByBrowseId(browseId)

    /**
     * Saves a YouTube Music playlist to the library with [songs] (upstream's bookmark), and
     * returns the copy's id. Someone else's playlist is saved to the account too.
     */
    suspend fun saveOnline(
        playlist: PlaylistItem,
        songs: List<SongItem>,
    ): String {
        database.playlistByBrowseId(playlist.id).first()?.let { return it.id }
        val copy =
            PlaylistEntity(
                name = playlist.title,
                browseId = playlist.id,
                bookmarkedAt = LocalDateTime.now(),
                isEditable = playlist.isEditable,
                thumbnailUrl = playlist.thumbnail,
                remoteSongCount = songs.size,
                playEndpointParams = playlist.playEndpoint?.params,
                shuffleEndpointParams = playlist.shuffleEndpoint?.params,
                radioEndpointParams = playlist.radioEndpoint?.params,
            )
        database.withTransaction {
            insert(copy)
            songs.forEachIndexed { position, song ->
                val metadata = song.toMediaMetadata()
                insert(metadata)
                insert(PlaylistSongMap(playlistId = copy.id, songId = song.id, position = position, setVideoId = song.setVideoId))
            }
        }
        if (!playlist.isEditable) writeBack?.playlistSaved(playlist.id, true)
        return copy.id
    }

    /** Takes the library's copy of someone else's playlist out again. */
    fun removeSaved(copy: PlaylistEntity): Job =
        jobs.launch("take a playlist out of the library") {
            database.withTransaction {
                removeAllPlaylistTags(copy.id)
                delete(copy)
            }
            val browseId = copy.browseId
            if (browseId != null && !copy.isEditable) writeBack?.playlistSaved(browseId, false)
        }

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
            val before = database.getPlaylistById(id)?.playlist ?: return@launch
            if (before.name == title) return@launch
            val sent = onYouTube(before, songId = null) { remote, browseId -> remote.renamePlaylist(browseId, title) }
            if (!sent) return@launch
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
    ): Job = add(id, listOf(track))

    /**
     * Adds songs at the end, in their order, leaving out the ones already there. Stops at the
     * first one YouTube Music refuses. One message tells what happened.
     */
    fun add(
        id: String,
        tracks: List<Track>,
    ): Job =
        jobs.launch("add songs to a playlist") {
            val before = database.getPlaylistById(id)?.playlist ?: return@launch
            var added = false
            for (track in tracks.distinctBy { it.id }) {
                if (database.checkInPlaylist(id, track.id) > 0) continue
                var entryId: String? = null
                val sent =
                    onYouTube(before, track.id) { remote, browseId -> entryId = remote.addToPlaylist(browseId, track.id) }
                if (!sent) return@launch
                added =
                    database.withTransaction {
                        val playlist = getPlaylistById(id)?.playlist ?: return@withTransaction added
                        if (checkInPlaylist(id, track.id) > 0) return@withTransaction added
                        append(id, track, (maxPlaylistSongPosition(id) ?: -1) + 1, entryId)
                        update(playlist.copy(lastUpdateTime = LocalDateTime.now()))
                        true
                    }
            }
            val name = database.getPlaylistById(id)?.playlist?.name ?: return@launch
            notices?.show(if (added) Notice.AddedToPlaylist(name) else Notice.AlreadyInPlaylist(name))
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
            val playlist = database.getPlaylistById(id)?.playlist ?: return@launch
            val before = database.playlistSongMaps(id, 0)
            // Here first, so the dragged song stays where it was dropped.
            database.withTransaction { move(id, from, to) }
            val moved = before.firstOrNull { it.position == from } ?: return@launch
            val entry = moved.setVideoId ?: return@launch
            // The entry it now stands in front of, counted before the move (as upstream).
            val next = before.firstOrNull { it.position == if (from > to) to else to + 1 }?.setVideoId
            val sent = onYouTube(playlist, moved.songId) { remote, browseId -> remote.moveInPlaylist(browseId, entry, next) }
            if (!sent) database.withTransaction { move(id, to, from) }
        }

    /**
     * For a synced playlist, makes [change] on YouTube Music first. False means YouTube Music
     * did not take it (a message says so), and nothing may change here.
     */
    private suspend fun onYouTube(
        playlist: PlaylistEntity,
        songId: String?,
        change: suspend (YtmWriteBack, String) -> Unit,
    ): Boolean {
        val remote = writeBack ?: return true
        val localSong = songId != null && database.getSongById(songId)?.song?.isLocal == true
        if (localSong || !remote.handles(playlist)) return true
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

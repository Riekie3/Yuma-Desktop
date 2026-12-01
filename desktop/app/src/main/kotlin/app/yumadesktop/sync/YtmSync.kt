/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/utils/YtmSync.kt @ 525b6cf
 * Changed for the desktop: upstream un-marks everything the account does not list; here a sync
 * only un-marks what a sync put there (see SyncRecord.kt), so likes and library items made on
 * this PC stay. Lists must arrive complete. Duplicate playlists are not deleted.
 */
package app.yumadesktop.sync

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.data.db.entities.ArtistEntity
import app.yumadesktop.data.db.entities.PlaylistEntity
import app.yumadesktop.data.db.entities.PlaylistSongMap
import app.yumadesktop.data.models.toMediaMetadata
import app.yumadesktop.platform.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.AlbumPage
import java.time.LocalDateTime

/** How many items of each kind the account has, and what could not be synced. */
data class SyncSummary(
    val counts: Map<SyncPart, Int> = emptyMap(),
    /** Kinds that could not be fetched or saved; their items on this PC were left as they are. */
    val failed: Set<SyncPart> = emptySet(),
    /** Albums and playlist song lists that could not be had, though their kind was synced. */
    val skipped: Int = 0,
) {
    fun count(part: SyncPart) = counts[part] ?: 0
}

/** The account changed while it was being synced: nothing more may be written for it. */
class AccountChangedException : Exception("The account changed during the sync")

/** What one sync is for. */
data class SyncTarget(
    val accountId: String,
    /** Browse ids of the playlists whose songs are synced; empty means all. */
    val selectedPlaylists: Set<String> = emptySet(),
    /** False once another account (or none) is in use. */
    val stillCurrent: () -> Boolean = { true },
)

/** Copies the account's liked songs, library, albums, artists and playlists into the database. */
class YtmSync(
    private val database: MusicDatabase,
    private val api: YtmApi,
    private val record: SyncRecordStore,
    private val recent: RecentLikes = RecentLikes(),
    private val now: () -> LocalDateTime = LocalDateTime::now,
) {
    /** Syncs every part in turn; a part that fails does not stop the others. */
    suspend fun sync(
        target: SyncTarget,
        onPart: (SyncPart) -> Unit = {},
    ): SyncSummary {
        val run = Run(target)
        for (part in SyncPart.entries) {
            run.ensureCurrent()
            onPart(part)
            try {
                when (part) {
                    SyncPart.LIKED_SONGS -> run.likedSongs()
                    SyncPart.LIBRARY_SONGS -> run.librarySongs()
                    SyncPart.ALBUMS -> run.albums()
                    SyncPart.ARTISTS -> run.artists()
                    SyncPart.PLAYLISTS -> run.playlists()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: AccountChangedException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Could not sync ${part.words}: ${describe(error)}")
                run.failed += part
            }
        }
        val summary = SyncSummary(run.counts, run.failed, run.skipped)
        Log.i(
            TAG,
            "Synced " + SyncPart.entries.joinToString { "${it.words} ${if (it in summary.failed) "failed" else summary.count(it)}" } +
                "; skipped ${summary.skipped}",
        )
        return summary
    }

    private inner class Run(
        private val target: SyncTarget,
    ) {
        val counts = mutableMapOf<SyncPart, Int>()
        val failed = mutableSetOf<SyncPart>()
        var skipped = 0

        fun ensureCurrent() {
            if (!target.stillCurrent()) throw AccountChangedException()
        }

        suspend fun likedSongs() {
            val remote = api.playlist(LIKED_PLAYLIST).getOrThrow().songs.distinctBy { it.id }
            reconcile(SyncPart.LIKED_SONGS, remote, SongItem::id, protect = { it in recent }) { stale ->
                val base = now()
                database.withTransaction {
                    stale.forEach { id ->
                        val song = getSongById(id)?.song ?: return@forEach
                        if (song.isLocal || !song.likedYtm) return@forEach
                        update(
                            song.copy(
                                likedYtm = false,
                                liked = song.likedSpotify,
                                likedDate = song.likedDate.takeIf { song.likedSpotify },
                            ),
                        )
                    }
                    val marked = mutableSetOf<String>()
                    remote.forEachIndexed { index, item ->
                        if (item.id in recent) return@forEachIndexed
                        // The first is the newest like; the dates keep that order.
                        val date = base.minusSeconds(index.toLong())
                        val song = getSongById(item.id)?.song
                        if (song == null) {
                            insert(item.toMediaMetadata()) { it.copy(liked = true, likedYtm = true, likedDate = date) }
                            marked += item.id
                        } else if (!song.liked || !song.likedYtm) {
                            update(song.copy(liked = true, likedYtm = true, likedDate = song.likedDate ?: date))
                            marked += item.id
                        }
                    }
                    marked
                }
            }
        }

        suspend fun librarySongs() {
            val remote = api.librarySongs().getOrThrow().distinctBy { it.id }
            reconcile(SyncPart.LIBRARY_SONGS, remote, SongItem::id) { stale ->
                val base = now()
                database.withTransaction {
                    stale.forEach { id ->
                        val song = getSongById(id)?.song ?: return@forEach
                        // A liked song stays in the library, as when it is liked here.
                        if (!song.isLocal && !song.liked && song.inLibrary != null) update(song.copy(inLibrary = null))
                    }
                    val marked = mutableSetOf<String>()
                    remote.forEachIndexed { index, item ->
                        val date = base.minusSeconds(index.toLong())
                        val song = getSongById(item.id)?.song
                        if (song == null) {
                            insert(item.toMediaMetadata()) { it.copy(inLibrary = date) }
                            marked += item.id
                        } else if (song.inLibrary == null) {
                            update(song.copy(inLibrary = date))
                            marked += item.id
                        }
                    }
                    marked
                }
            }
        }

        suspend fun albums() {
            val remote = api.savedAlbums().getOrThrow().distinctBy { it.browseId }
            val pages = newAlbumPages(remote)
            reconcile(SyncPart.ALBUMS, remote, AlbumItem::browseId) { stale ->
                val base = now()
                database.withTransaction {
                    stale.forEach { id ->
                        val album = getAlbumEntitiesByIds(listOf(id)).firstOrNull() ?: return@forEach
                        if (!album.isLocal && album.bookmarkedAt != null) update(album.copy(bookmarkedAt = null))
                    }
                    val marked = mutableSetOf<String>()
                    remote.forEachIndexed { index, item ->
                        pages[item.browseId]?.let { insert(it) }
                        val album = getAlbumEntitiesByIds(listOf(item.browseId)).firstOrNull()
                        if (album != null && album.bookmarkedAt == null) {
                            update(album.copy(bookmarkedAt = base.minusSeconds(index.toLong())))
                            marked += item.browseId
                        }
                    }
                    marked
                }
            }
        }

        /** The pages (with the songs) of the albums that are new here, fetched before anything changes. */
        private suspend fun newAlbumPages(remote: List<AlbumItem>): Map<String, AlbumPage> {
            val known =
                remote
                    .map { it.browseId }
                    .chunked(500)
                    .flatMap { database.getAlbumEntitiesByIds(it) }
                    .mapTo(HashSet()) { it.id }
            val pages = mutableMapOf<String, AlbumPage>()
            remote.filter { it.browseId !in known }.forEach { item ->
                val page = api.album(item.browseId).getOrNull()
                ensureCurrent()
                if (page == null) {
                    skipped++
                } else {
                    // Filed under the id the account lists it with.
                    pages[item.browseId] = page.copy(album = page.album.copy(browseId = item.browseId))
                }
            }
            return pages
        }

        suspend fun artists() {
            val remote = api.subscribedArtists().getOrThrow().distinctBy { it.id }
            reconcile(SyncPart.ARTISTS, remote, ArtistItem::id) { stale ->
                val base = now()
                database.withTransaction {
                    stale.forEach { id ->
                        val artist = getArtistById(id) ?: return@forEach
                        if (!artist.isLocal && artist.bookmarkedAt != null) update(artist.copy(bookmarkedAt = null))
                    }
                    val marked = mutableSetOf<String>()
                    remote.forEachIndexed { index, item ->
                        val date = base.minusSeconds(index.toLong())
                        val artist = getArtistById(item.id)
                        if (artist == null) {
                            insert(
                                ArtistEntity(
                                    id = item.id,
                                    name = item.title,
                                    thumbnailUrl = item.thumbnail,
                                    channelId = item.channelId,
                                    bookmarkedAt = date,
                                ),
                            )
                            marked += item.id
                        } else {
                            val updated =
                                artist.copy(
                                    name = item.title,
                                    thumbnailUrl = item.thumbnail ?: artist.thumbnailUrl,
                                    channelId = item.channelId ?: artist.channelId,
                                    bookmarkedAt = artist.bookmarkedAt ?: date,
                                )
                            if (updated != artist) update(updated.copy(lastUpdateTime = base))
                            if (artist.bookmarkedAt == null) marked += item.id
                        }
                    }
                    marked
                }
            }
        }

        suspend fun playlists() {
            val remote =
                api
                    .savedPlaylists()
                    .getOrThrow()
                    // "Liked music" is the liked songs; "SE" is the saved episodes (podcasts).
                    .filterNot { it.id == LIKED_PLAYLIST || it.id == EPISODES_PLAYLIST }
                    .distinctBy { it.id }
            reconcile(SyncPart.PLAYLISTS, remote, PlaylistItem::id) { stale ->
                val base = now()
                database.withTransaction {
                    stale.forEach { browseId ->
                        val playlist = playlistEntityByBrowseId(browseId) ?: return@forEach
                        if (playlist.bookmarkedAt != null) update(playlist.copy(bookmarkedAt = null, lastUpdateTime = base))
                    }
                    val marked = mutableSetOf<String>()
                    remote.forEachIndexed { index, item ->
                        val date = base.minusSeconds(index.toLong())
                        val playlist = playlistEntityByBrowseId(item.id)
                        if (playlist == null) {
                            val created = PlaylistEntity(name = item.title, browseId = item.id, bookmarkedAt = date)
                            insert(created)
                            update(created, item)
                            marked += item.id
                        } else {
                            // The list of playlists often leaves out that one can be edited; what
                            // its own page said last time stays until the page is read again.
                            val editable = item.isEditable || playlist.isEditable
                            update(playlist.copy(bookmarkedAt = playlist.bookmarkedAt ?: date), item.copy(isEditable = editable))
                            if (playlist.bookmarkedAt == null) marked += item.id
                        }
                    }
                    marked
                }
            }
            val chosen = target.selectedPlaylists
            remote.filter { chosen.isEmpty() || it.id in chosen }.forEach { playlistSongs(it) }
        }

        private suspend fun playlistSongs(item: PlaylistItem) {
            val asked = now()
            val fetched = api.playlist(item.id).getOrNull()
            ensureCurrent()
            if (fetched == null) {
                skipped++
                return
            }
            val editable = item.isEditable || fetched.editable
            database.withTransaction {
                val playlist = playlistEntityByBrowseId(item.id) ?: return@withTransaction
                if (playlist.isEditable != editable) update(playlist.copy(isEditable = editable))
            }
            // Entries of your own playlists carry an id of their own (needed to remove them).
            // Some lists made by YouTube have none at all: those are taken as they are.
            val entries = fetched.songs.filter { !it.setVideoId.isNullOrBlank() }
            val songs = if (entries.isEmpty() && !editable) fetched.songs else entries
            // As upstream: an empty answer does not empty the playlist here.
            if (songs.isEmpty()) return
            database.withTransaction {
                val playlist = playlistEntityByBrowseId(item.id) ?: return@withTransaction
                // Changed here while YouTube was answering: that answer is already old.
                if (playlist.lastUpdateTime?.isAfter(asked) == true) return@withTransaction
                val here = playlistSongMaps(playlist.id, 0).map { it.songId to it.setVideoId }
                if (here == songs.map { it.id to it.setVideoId }) return@withTransaction
                clearPlaylist(playlist.id)
                songs.forEachIndexed { position, song ->
                    insert(song.toMediaMetadata())
                    insert(
                        PlaylistSongMap(
                            songId = song.id,
                            playlistId = playlist.id,
                            position = position,
                            setVideoId = song.setVideoId,
                        ),
                    )
                }
            }
        }

        /**
         * Brings one kind in line with the account. [apply] gets the ids to take away (put there
         * by a sync, no longer in the account), saves [remote], and returns what it newly marked.
         * An empty list from the account that was synced last time takes nothing away: YouTube
         * sometimes answers with nothing. Items [protect] names are not taken away now.
         */
        private suspend fun <T> reconcile(
            part: SyncPart,
            remote: List<T>,
            id: (T) -> String,
            protect: (String) -> Boolean = { false },
            apply: suspend (stale: Set<String>) -> Set<String>,
        ) {
            ensureCurrent()
            val before = record.read()[part]
            counts[part] = remote.size
            if (remote.isEmpty() && before.accountId == target.accountId) return
            val remoteIds = remote.mapTo(HashSet(), id)
            ensureCurrent()
            // The library and the record of it are changed together, even if the sync is stopped now.
            withContext(NonCancellable) {
                val held = before.ids.filterTo(HashSet()) { it !in remoteIds && protect(it) }
                val marked = apply(before.ids - remoteIds - held)
                // From the record as it is now: a like sent meanwhile has been noted in it.
                record.update { saved ->
                    val kept = saved[part].ids.filterTo(HashSet()) { it in remoteIds || protect(it) }
                    saved.with(part, SyncedItems(target.accountId, kept + marked))
                }
            }
        }
    }

    /**
     * An error for the log: its kind and the start of its message. Parser messages can quote
     * the answer, which holds the account's data, so that part is cut off.
     */
    private fun describe(error: Throwable): String {
        val message =
            error.message
                ?.substringBefore("JSON input")
                ?.lineSequence()
                ?.firstOrNull()
                ?.take(300)
                .orEmpty()
        return "${error.javaClass.simpleName}: $message"
    }

    private val SyncPart.words: String
        get() = name.lowercase().replace('_', ' ')

    private companion object {
        const val TAG = "sync"
        const val LIKED_PLAYLIST = "LM"
        const val EPISODES_PLAYLIST = "SE"
    }
}

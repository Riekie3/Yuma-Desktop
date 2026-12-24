/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/utils/SyncLikes.kt (likeSong) and
 * the playlist add and remove calls of app/src/main/kotlin/moe/rukamori/archivetune/ui/menu @ 525b6cf.
 * Changed for the desktop: a playlist is changed here only after YouTube Music accepted it.
 */
package app.yumadesktop.sync

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.data.db.entities.PlaylistEntity
import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.platform.Log
import app.yumadesktop.youtube.SavedAccount
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sends likes and playlist changes made here to the account in use (task 4.5). Nothing is sent
 * while signed out, or with that account's "Auto sync with account" switched off.
 */
class YtmWriteBack(
    private val session: YouTubeSession,
    private val database: MusicDatabase,
    private val api: YtmEdits,
    private val record: SyncRecordStore,
    private val recent: RecentLikes,
    private val notices: Notices? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    // One like at a time, each sending what is saved by then: the last change wins.
    private val likes = Mutex()

    /** The like of [songId] was changed here. Returns at once. */
    fun likeChanged(songId: String): Job {
        recent.mark(songId)
        return scope.launch {
            likes.withLock {
                try {
                    sendLike(songId)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "A like was not sent to YouTube Music: ${error.javaClass.simpleName}")
                    notices?.show(Notice.LikeNotSent)
                }
            }
        }
    }

    /**
     * The dislike of [songId] was changed here; [disliked] says how it stands when it is sent.
     * Returns at once.
     */
    fun dislikeChanged(
        songId: String,
        disliked: suspend () -> Boolean,
    ): Job {
        recent.mark(songId)
        return scope.launch {
            likes.withLock {
                try {
                    val (account, changes) = target() ?: return@withLock
                    val song = database.getSongById(songId)?.song
                    if (song?.isLocal == true || session.accountChanges != changes) return@withLock
                    val now = disliked()
                    // A like made meanwhile has replaced the rating already.
                    if (now) {
                        api.dislike(songId).getOrThrow()
                        remember(SyncPart.LIKED_SONGS, account, songId, false)
                    } else if (song?.likedYtm != true) {
                        api.like(songId, false).getOrThrow()
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "A dislike was not sent to YouTube Music: ${error.javaClass.simpleName}")
                    notices?.show(Notice.LikeNotSent)
                }
            }
        }
    }

    /** The album [albumId] was saved to or taken out of the library here. Returns at once. */
    fun albumChanged(albumId: String): Job =
        send("An album") { (account, changes) ->
            val album = database.album(albumId).first()?.album ?: return@send
            val playlistId = album.playlistId
            if (album.isLocal || playlistId == null || session.accountChanges != changes) return@send
            val saved = album.bookmarkedAt != null
            api.saveList(playlistId, saved).getOrThrow()
            remember(SyncPart.ALBUMS, account, albumId, saved)
        }

    /** The artist [artistId] was subscribed to or dropped here. Returns at once. */
    fun artistChanged(artistId: String): Job =
        send("A subscription") { (account, changes) ->
            val artist = database.getArtistById(artistId) ?: return@send
            if (artist.isLocal || !artist.isYouTubeArtist || session.accountChanges != changes) return@send
            val subscribed = artist.bookmarkedAt != null
            api.subscribe(artistId, artist.channelId, subscribed).getOrThrow()
            remember(SyncPart.ARTISTS, account, artistId, subscribed)
        }

    /** Someone else's playlist was saved to or taken out of the library here. Returns at once. */
    fun playlistSaved(
        browseId: String,
        saved: Boolean,
    ): Job =
        send("A playlist") { (account, changes) ->
            if (session.accountChanges != changes) return@send
            api.saveList(browseId, saved).getOrThrow()
            remember(SyncPart.PLAYLISTS, account, browseId, saved)
        }

    suspend fun renamePlaylist(
        browseId: String,
        name: String,
    ) = api.renamePlaylist(browseId, name).getOrThrow()

    suspend fun moveInPlaylist(
        browseId: String,
        entryId: String,
        beforeEntryId: String?,
    ) = api.moveInPlaylist(browseId, entryId, beforeEntryId).getOrThrow()

    /** One change at a time, each sending what is saved by then: the last change wins. */
    private fun send(
        what: String,
        change: suspend (Pair<SavedAccount, Int>) -> Unit,
    ): Job =
        scope.launch {
            likes.withLock {
                try {
                    change(target() ?: return@withLock)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "$what was not sent to YouTube Music: ${error.javaClass.simpleName}")
                    notices?.show(Notice.SaveNotSent)
                }
            }
        }

    /** What the account has now is the account's, so a later sync may take it away again. */
    private suspend fun remember(
        part: SyncPart,
        account: SavedAccount,
        id: String,
        present: Boolean,
    ) {
        record.update { saved ->
            val items = saved[part]
            if (items.accountId.isNotEmpty() && items.accountId != account.id) return@update saved
            val ids = if (present) items.ids + id else items.ids - id
            saved.with(part, SyncedItems(account.id, ids))
        }
        Log.i(TAG, "Sent a ${part.name.lowercase()} change to YouTube Music")
    }

    /** Whether a change to [playlist] has to be made on YouTube Music too. */
    suspend fun handles(playlist: PlaylistEntity): Boolean =
        playlist.browseId != null && playlist.isEditable && !playlist.isLocal && target() != null

    /** Adds the song to the playlist on YouTube Music; returns the id of the new entry. */
    suspend fun addToPlaylist(
        browseId: String,
        songId: String,
    ): String = api.addToPlaylist(browseId, songId).getOrThrow()

    /**
     * Takes an entry out of the playlist on YouTube Music. Without its [entryId] the account's
     * playlist is asked, leaving the entries in [otherEntryIds] alone; a song that isn't on
     * the playlist there needs no removing.
     */
    suspend fun removeFromPlaylist(
        browseId: String,
        songId: String,
        entryId: String?,
        otherEntryIds: Set<String>,
    ) {
        val id = entryId ?: api.entryIds(browseId, songId).getOrThrow().firstOrNull { it !in otherEntryIds } ?: return
        api.removeFromPlaylist(browseId, songId, id).getOrThrow()
    }

    /** At app exit: changes that are on their way get a moment to arrive. */
    override fun close() {
        runBlocking {
            withTimeoutOrNull(CLOSE_WAIT_MS) { scope.coroutineContext.job.children.toList().joinAll() }
        }
        scope.cancel()
    }

    private suspend fun sendLike(songId: String) {
        val (account, changes) = target() ?: return
        val song = database.getSongById(songId)?.song ?: return
        if (song.isLocal) return
        val liked = song.likedYtm
        // Not if another account came into use meanwhile.
        if (session.accountChanges != changes) return
        api.like(songId, liked).getOrThrow()
        recent.mark(songId)
        // It is the account's like now, so a later sync may take it away again.
        record.update { saved ->
            val items = saved[SyncPart.LIKED_SONGS]
            if (items.accountId.isNotEmpty() && items.accountId != account.id) return@update saved
            val ids = if (liked) items.ids + songId else items.ids - songId
            saved.with(SyncPart.LIKED_SONGS, SyncedItems(account.id, ids))
        }
        Log.i(TAG, "Sent a ${if (liked) "like" else "removed like"} to YouTube Music")
    }

    /** The account to send to, with the count of account changes at that moment. */
    private suspend fun target(): Pair<SavedAccount, Int>? {
        session.loadAccount()
        val changes = session.accountChanges
        val account = session.savedAccounts.value.firstOrNull { it.isActive && it.ytmSync } ?: return null
        session.prepare()
        return account to changes
    }

    private companion object {
        const val TAG = "sync"
        const val CLOSE_WAIT_MS = 2_000L
    }
}

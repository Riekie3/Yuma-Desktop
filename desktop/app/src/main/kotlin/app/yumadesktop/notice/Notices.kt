/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.notice

import app.yumadesktop.download.QueueStop
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** A short message that pops up above the player bar and goes away by itself. */
sealed interface Notice {
    /** SponsorBlock jumped over part of the song. */
    data class SkippedPart(
        val nonMusicOnly: Boolean,
    ) : Notice

    /** A song could not be played, so the next one was started. */
    data class SongSkipped(
        val title: String,
    ) : Notice

    data class AddedToPlaylist(
        val playlist: String,
    ) : Notice

    /** The song is in that playlist already, so it was not added again. */
    data class AlreadyInPlaylist(
        val playlist: String,
    ) : Notice

    data class ArtistBlocked(
        val name: String,
    ) : Notice

    /** A song was disliked; [undo] takes that back. */
    data class Disliked(
        val undo: () -> Unit,
    ) : Notice

    /** Speed dial holds as many things as it can. */
    data object SpeedDialFull : Notice

    /** A change to the library could not be saved. */
    data object SaveFailed : Notice

    /** A like is saved here, but YouTube Music did not get it. */
    data object LikeNotSent : Notice

    /** A saved album or subscription is saved here, but YouTube Music did not get it. */
    data object SaveNotSent : Notice

    /** Songs chosen from a menu went to the end of the queue. */
    data object AddedToQueue : Notice

    /** Songs chosen from a menu play after the current one. */
    data object PlayingNext : Notice

    /** The songs behind a menu choice could not be read. */
    data object SongsNotRead : Notice

    /** Songs chosen to be kept on this computer are in the download queue. */
    data object AddedToDownloads : Notice

    /** The whole download queue stopped, for [reason]. */
    data class DownloadsStopped(
        val reason: QueueStop,
    ) : Notice

    /** A link was put on the clipboard. */
    data object LinkCopied : Notice

    /** YouTube Music did not take a change to this playlist, so it was not changed here either. */
    data class PlaylistNotChanged(
        val playlist: String,
    ) : Notice
}

/** Where the app's parts send [Notice]s; the window shows them. Safe from any thread. */
class Notices {
    private val mutable = MutableSharedFlow<Notice>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val messages: SharedFlow<Notice> = mutable.asSharedFlow()

    fun show(notice: Notice) {
        mutable.tryEmit(notice)
    }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The "notices" topic: what ui/shell/NoticePopup.kt showed, as the name of a text and its values.
package app.yumadesktop.brain.topics

import app.yumadesktop.brain.NoticeValue
import app.yumadesktop.download.QueueStop
import app.yumadesktop.notice.Notice
import java.util.concurrent.atomic.AtomicInteger

/** Turns notices into messages and keeps what "Undo" does for the last few. */
internal class NoticeBook {
    private val number = AtomicInteger()
    private val undos = LinkedHashMap<Int, () -> Unit>()

    fun value(notice: Notice): NoticeValue {
        val n = number.incrementAndGet()
        val (code, args) = textOf(notice)
        if (notice !is Notice.Disliked) return NoticeValue(n, code, args, action = null)
        synchronized(undos) {
            undos[n] = notice.undo
            while (undos.size > KEPT) undos.remove(undos.keys.first())
        }
        return NoticeValue(n, code, args, action = "undo")
    }

    /** The button of notice [n] was pressed. Twice, or too late, does nothing. */
    fun act(n: Int) {
        synchronized(undos) { undos.remove(n) }?.invoke()
    }

    private companion object {
        const val KEPT = 8
    }
}

/** The name of the text in composeResources and what goes into it. */
internal fun textOf(notice: Notice): Pair<String, List<String>> =
    when (notice) {
        is Notice.SkippedPart -> (if (notice.nonMusicOnly) "desktop_skipped_non_music" else "desktop_skipped_part") to emptyList()
        is Notice.SongSkipped -> "desktop_song_skipped" to listOf(notice.title)
        is Notice.AddedToPlaylist -> "added_to_playlist" to listOf(notice.playlist)
        is Notice.AlreadyInPlaylist -> "desktop_already_in_playlist" to listOf(notice.playlist)
        is Notice.ArtistBlocked -> "desktop_artist_blocked" to listOf(notice.name)
        is Notice.Disliked -> "disliked_track" to emptyList()
        Notice.SpeedDialFull -> "desktop_speed_dial_full" to emptyList()
        Notice.SaveFailed -> "desktop_save_failed" to emptyList()
        Notice.LikeNotSent -> "desktop_like_not_sent" to emptyList()
        Notice.SaveNotSent -> "desktop_save_not_sent" to emptyList()
        Notice.LinkCopied -> "link_copied" to emptyList()
        Notice.AddedToQueue -> "desktop_added_to_queue" to emptyList()
        Notice.PlayingNext -> "desktop_playing_next" to emptyList()
        Notice.SongsNotRead -> "desktop_songs_not_read" to emptyList()
        Notice.AddedToDownloads -> "desktop_added_to_downloads" to emptyList()
        is Notice.DownloadsStopped -> textOf(notice.reason) to emptyList()
        is Notice.PlaylistNotChanged -> "desktop_playlist_not_changed" to listOf(notice.playlist)
    }

private fun textOf(reason: QueueStop): String =
    when (reason) {
        QueueStop.BOT_CHECK -> "desktop_downloads_stopped_bot"
        QueueStop.SIGN_IN_REQUIRED -> "desktop_downloads_stopped_sign_in"
        QueueStop.RATE_LIMITED -> "desktop_downloads_stopped_rate"
        QueueStop.NETWORK -> "desktop_downloads_stopped_network"
        QueueStop.DISK_FULL -> "desktop_downloads_stopped_disk"
        QueueStop.BY_USER -> "desktop_downloads_stopped_user"
    }

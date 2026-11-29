/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.media

import app.yumadesktop.platform.Log
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.PlayerState
import app.yumadesktop.player.QueueState
import app.yumadesktop.ui.images.resizeThumbnail
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Buttons Windows can send: media keys, headset buttons, the volume overlay. */
enum class MediaButton { PLAY, PAUSE, PLAY_PAUSE, NEXT, PREVIOUS, STOP }

enum class MediaStatus { CLOSED, PLAYING, PAUSED, STOPPED }

/** What Windows shows about the current song. */
data class MediaInfo(
    val title: String? = null,
    val artist: String? = null,
    val thumbnailUrl: String? = null,
    val status: MediaStatus = MediaStatus.CLOSED,
    val canPrevious: Boolean = false,
    val canNext: Boolean = false,
)

/** The operating system's media controls. Calls return at once; [close] lets go of them. */
interface SystemMediaControls : AutoCloseable {
    fun update(info: MediaInfo)
}

/**
 * Keeps the system media controls in step with the [player] and turns their buttons into
 * player actions. Pure Kotlin; the Windows part is [WindowsMediaControls].
 */
class MediaSession(
    private val player: PlayerController,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    @Volatile
    private var controls: SystemMediaControls? = null

    /** Starts showing the player in [systemControls]. Call once. */
    fun attach(systemControls: SystemMediaControls) {
        controls = systemControls
        scope.launch {
            combine(player.state, player.queue.state, ::info)
                .distinctUntilChanged()
                .collect { systemControls.update(it) }
        }
    }

    fun onButton(button: MediaButton) {
        Log.i(TAG, "Media button: $button")
        when (button) {
            MediaButton.PLAY -> player.resume()
            MediaButton.PAUSE, MediaButton.STOP -> player.pause()
            MediaButton.PLAY_PAUSE -> player.togglePlayPause()
            MediaButton.NEXT -> player.next()
            MediaButton.PREVIOUS -> player.previous()
        }
    }

    override fun close() {
        scope.cancel()
        controls?.close()
        controls = null
    }

    companion object {
        private const val TAG = "media"

        /** Cover size asked from Google's image servers for the Windows overlay. */
        private const val ThumbnailPx = 300

        fun info(
            state: PlayerState,
            songs: QueueState,
        ): MediaInfo {
            val track = songs.current?.track ?: return MediaInfo()
            val status =
                when {
                    state.status == PlaybackStatus.ENDED -> MediaStatus.STOPPED
                    // While a song loads, show what the user asked for, so the key does the expected thing.
                    state.showsPause -> MediaStatus.PLAYING
                    else -> MediaStatus.PAUSED
                }
            return MediaInfo(
                title = track.title,
                artist = track.artists,
                thumbnailUrl = track.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { resizeThumbnail(it, ThumbnailPx) },
                status = status,
                canPrevious = true,
                canNext = songs.hasNext,
            )
        }
    }
}

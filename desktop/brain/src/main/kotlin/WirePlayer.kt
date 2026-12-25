/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// Player and queue (R1.4). The other half is yd-bridge/src/messages_player.rs.
package app.yumadesktop.brain

import app.yumadesktop.player.RepeatMode
import app.yumadesktop.player.Track
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What the now-playing bar and the queue panel can ask for. A `key` names one place in the queue. */
@Serializable
sealed interface PlayerCommand : Command {
    /** Replaces the queue with [tracks] and plays the one at [index]; -1: the first that is not disliked. */
    @Serializable
    @SerialName("play")
    data class Play(
        val tracks: List<Track>,
        val index: Int,
    ) : PlayerCommand

    @Serializable
    @SerialName("play_pause")
    data object PlayPause : PlayerCommand

    @Serializable
    @SerialName("next")
    data object Next : PlayerCommand

    @Serializable
    @SerialName("previous")
    data object Previous : PlayerCommand

    /** Sent once, when the seek bar is let go. */
    @Serializable
    @SerialName("seek")
    data class Seek(
        val ms: Long,
    ) : PlayerCommand

    /** 0 to 1. */
    @Serializable
    @SerialName("volume")
    data class Volume(
        val volume: Float,
    ) : PlayerCommand

    @Serializable
    @SerialName("mute")
    data object Mute : PlayerCommand

    @Serializable
    @SerialName("speed")
    data class Speed(
        val speed: Float,
    ) : PlayerCommand

    /** Shuffle on or off. */
    @Serializable
    @SerialName("shuffle")
    data object Shuffle : PlayerCommand

    /** Off, all, one, off. */
    @Serializable
    @SerialName("repeat")
    data object Repeat : PlayerCommand

    @Serializable
    @SerialName("queue_select")
    data class QueueSelect(
        val key: Long,
    ) : PlayerCommand

    @Serializable
    @SerialName("queue_remove")
    data class QueueRemove(
        val key: Long,
    ) : PlayerCommand

    /** Drag and drop: [key] takes the place where [overKey] is now. */
    @Serializable
    @SerialName("queue_move")
    data class QueueMove(
        val key: Long,
        val overKey: Long,
    ) : PlayerCommand

    /** "Play next" for a song already in the queue. */
    @Serializable
    @SerialName("queue_move_next")
    data class QueueMoveNext(
        val key: Long,
    ) : PlayerCommand

    @Serializable
    @SerialName("play_next")
    data class PlayNext(
        val tracks: List<Track>,
    ) : PlayerCommand

    @Serializable
    @SerialName("add_to_queue")
    data class AddToQueue(
        val tracks: List<Track>,
    ) : PlayerCommand

    @Serializable
    @SerialName("sleep_in")
    data class SleepIn(
        val minutes: Int,
    ) : PlayerCommand

    @Serializable
    @SerialName("sleep_at_song_end")
    data object SleepAtSongEnd : PlayerCommand

    @Serializable
    @SerialName("sleep_off")
    data object SleepOff : PlayerCommand
}

@Serializable
sealed interface PlayerWatch : Watch {
    @Serializable
    @SerialName("player")
    data class Player(
        override val sub: Int,
    ) : PlayerWatch

    @Serializable
    @SerialName("position")
    data class Position(
        override val sub: Int,
    ) : PlayerWatch

    @Serializable
    @SerialName("queue")
    data class Queue(
        override val sub: Int,
    ) : PlayerWatch
}

@Serializable
data class SleepValue(
    /** "off", "counting" or "song_end". */
    val mode: String,
    /** Only while counting. */
    val remainingMs: Long?,
)

@Serializable
data class PlayerValue(
    /** "idle", "loading", "playing", "paused" or "ended". */
    val status: String,
    /** The main button offers "pause". */
    val showsPause: Boolean,
    val track: Track?,
    /** "bot_check", "sign_in_required", "unavailable", "network", "no_stream", "player" or nothing. */
    val problem: String?,
    val volume: Float,
    val speed: Float,
    val liked: Boolean,
    val disliked: Boolean,
    val downloaded: Boolean,
    val sleep: SleepValue,
)

/**
 * Where the song was at [atMs] (Unix time). While [playing], the window adds the time since then,
 * times [speed]. Sent when that no longer holds, and at most once a second otherwise.
 */
@Serializable
data class PositionValue(
    val positionMs: Long,
    val durationMs: Long?,
    val atMs: Long,
    val speed: Float,
    val playing: Boolean,
)

@Serializable
data class QueueEntryValue(
    /** Stays the same when the song moves. */
    val key: Long,
    val track: Track,
)

@Serializable
data class QueueValue(
    val entries: List<QueueEntryValue>,
    /** -1 when the queue is empty. */
    val currentIndex: Int,
    val shuffled: Boolean,
    val repeat: RepeatMode,
    val hasNext: Boolean,
    val hasPrevious: Boolean,
)

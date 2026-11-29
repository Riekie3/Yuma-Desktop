/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

enum class PlaybackStatus {
    /** Nothing loaded. */
    IDLE,

    /** A track was asked for and is being opened. */
    LOADING,

    /** Playing, but waiting for more data from the network. */
    BUFFERING,
    PLAYING,
    PAUSED,

    /** The track played to its end. */
    ENDED,
}

sealed interface PlayerEvent {
    /** The track played to its end (not sent when it was stopped or replaced). */
    data object Ended : PlayerEvent

    /** Loading or playing failed, or a setting was refused. Safe to show; holds no addresses. */
    data class Error(
        val message: String,
        /** False when only a setting was refused and the track keeps playing. */
        val trackFailed: Boolean = true,
    ) : PlayerEvent
}

/**
 * Plays one audio track at a time. Every action returns at once (the work happens on the
 * engine's own threads), so it is safe to call from the UI thread; watch the flows for results.
 */
interface PlayerEngine : AutoCloseable {
    val status: StateFlow<PlaybackStatus>

    /** Milliseconds into the track. */
    val positionMs: StateFlow<Long>

    /** Length in milliseconds, or null while unknown. */
    val durationMs: StateFlow<Long?>

    /** 0.0 (silent) to 1.0 (full). */
    val volume: StateFlow<Float>

    /** 1.0 is normal speed. */
    val speed: StateFlow<Float>

    /** One-off happenings. Not replayed: collect before acting. */
    val events: SharedFlow<PlayerEvent>

    /**
     * Opens [url] (http(s) address or local file), replacing the current track.
     * [headers] are sent with every request for this track; they may hold cookies, so they are never logged.
     */
    fun load(
        url: String,
        headers: Map<String, String> = emptyMap(),
        startPositionMs: Long = 0,
        playWhenReady: Boolean = true,
    )

    fun play()

    fun pause()

    /** Unloads the track. */
    fun stop()

    fun seekTo(positionMs: Long)

    fun setVolume(volume: Float)

    /** Clamped to 0.25..4.0; the pitch stays the same. */
    fun setSpeed(speed: Float)

    /**
     * Replaces the audio filters, applied live. Each entry is an FFmpeg filter, for example
     * `dynaudnorm=f=500` (volume levelling) or `equalizer=f=100:t=q:w=1:g=3`. Empty list = none.
     */
    fun setAudioFilters(filters: List<String>)

    /** Stops playing and frees the engine. Nothing works afterwards. */
    override fun close()
}

/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/utils/ScrobbleManager.kt @ 525b6cf.
 * The rules are the same: a song is scrobbled once it has really played for the shorter of
 * "percent of its length" and "delay seconds" (pauses do not count), songs no longer than the
 * minimum are never scrobbled, "now playing" is sent half a second after a song starts, and the
 * time sent is when the song started. Changed for the desktop: it watches the player's state
 * (as the history recorder does) instead of Media3 callbacks, and one timer serves both
 * Last.fm and ListenBrainz.
 */
package app.yumadesktop.scrobble

import app.yumadesktop.platform.Log
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerState
import app.yumadesktop.player.Track
import app.yumadesktop.settings.EnableLastFMScrobblingKey
import app.yumadesktop.settings.LastFMUseNowPlaying
import app.yumadesktop.settings.ListenBrainzEnabledKey
import app.yumadesktop.settings.ScrobbleDelayPercentKey
import app.yumadesktop.settings.ScrobbleDelaySecondsKey
import app.yumadesktop.settings.ScrobbleMinSongDurationKey
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.min

/** Upstream's defaults (`LastFM.DEFAULT_SCROBBLE_*`). */
const val DefaultScrobbleMinSongSeconds = 30
const val DefaultScrobbleDelayPercent = 0.5f
const val DefaultScrobbleDelaySeconds = 180

/** What the user chose about scrobbling. */
data class ScrobbleSettings(
    /** Last.fm: send scrobbles. */
    val lastFm: Boolean = false,
    /** Last.fm: also tell what is playing now. */
    val lastFmNowPlaying: Boolean = false,
    /** ListenBrainz: send listens (and what is playing now). */
    val listenBrainz: Boolean = false,
    /** Songs this long or shorter are not scrobbled. */
    val minSongSeconds: Int = DefaultScrobbleMinSongSeconds,
    /** How much of the song must have played, 0.3 to 0.95. */
    val delayPercent: Float = DefaultScrobbleDelayPercent,
    /** The most playing time that is ever asked for. */
    val delaySeconds: Int = DefaultScrobbleDelaySeconds,
)

val SettingsStore.scrobbleSettings: Flow<ScrobbleSettings>
    get() =
        data
            .map { saved ->
                ScrobbleSettings(
                    lastFm = saved[EnableLastFMScrobblingKey] ?: false,
                    lastFmNowPlaying = saved[LastFMUseNowPlaying] ?: false,
                    listenBrainz = saved[ListenBrainzEnabledKey] ?: false,
                    minSongSeconds = saved[ScrobbleMinSongDurationKey] ?: DefaultScrobbleMinSongSeconds,
                    delayPercent = saved[ScrobbleDelayPercentKey] ?: DefaultScrobbleDelayPercent,
                    delaySeconds = saved[ScrobbleDelaySecondsKey] ?: DefaultScrobbleDelaySeconds,
                )
            }.distinctUntilChanged()

/** One song being played, as the services are told about it. */
data class ScrobblePlay(
    val artist: String,
    val title: String,
    val album: String?,
    val durationSeconds: Int?,
    /** Unix time, in seconds, when the song started. */
    val startedAtSeconds: Long,
)

/** A place scrobbles are sent to. Both functions throw when the service did not take it. */
interface ScrobbleTarget {
    val name: String

    /** Whether finished plays should be sent now (switched on, and signed in). */
    fun scrobbles(settings: ScrobbleSettings): Boolean

    fun sendsNowPlaying(settings: ScrobbleSettings): Boolean

    suspend fun nowPlaying(play: ScrobblePlay)

    suspend fun scrobble(play: ScrobblePlay)
}

/**
 * How long a song of [durationSeconds] must have played before it counts, or null when it never
 * does (too short, or its length is not known).
 */
fun scrobbleThresholdMs(
    durationSeconds: Int?,
    settings: ScrobbleSettings,
): Long? {
    if (durationSeconds == null || durationSeconds <= settings.minSongSeconds) return null
    val byPercent = durationSeconds * 1000L * settings.delayPercent
    return min(byPercent.toLong(), settings.delaySeconds * 1000L).coerceAtLeast(0)
}

/**
 * Watches the player and tells the [targets] what is playing and what has been listened to.
 * Only time spent actually playing counts. A failed send is logged (without song names or
 * secrets) and not tried again, as on Android.
 */
class Scrobbler(
    states: Flow<PlayerState>,
    settings: Flow<ScrobbleSettings>,
    private val targets: List<ScrobbleTarget>,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val unixSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
    private val nowPlayingDelayMs: Long = 500,
) : AutoCloseable {
    private class Play(
        val number: Int,
        val track: Track,
        val startedAtSeconds: Long,
    ) {
        private var playedBeforeMs = 0L
        private var playingSinceMs: Long? = null
        var nowPlayingSent = false
        var scrobbled = false

        fun playedMs(now: Long): Long = playedBeforeMs + (playingSinceMs?.let { now - it } ?: 0)

        fun setPlaying(
            playing: Boolean,
            now: Long,
        ) {
            if (playing == (playingSinceMs != null)) return
            if (playing) {
                playingSinceMs = now
            } else {
                playedBeforeMs = playedMs(now)
                playingSinceMs = null
            }
        }

        fun snapshot() =
            ScrobblePlay(
                artist = track.artists,
                title = track.title,
                album = track.albumName,
                durationSeconds = track.durationSeconds,
                startedAtSeconds = startedAtSeconds,
            )
    }

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    // Only the (one at a time) body of the collector below touches it.
    private var play: Play? = null

    private val watching =
        scope.launch {
            states.combine(settings) { state, chosen -> state to chosen }.collectLatest { (state, chosen) ->
                val current = follow(state) ?: return@collectLatest
                if (state.status != PlaybackStatus.PLAYING) return@collectLatest

                val nowPlayingTargets = targets.filter { it.sendsNowPlaying(chosen) }
                if (!current.nowPlayingSent && nowPlayingTargets.isNotEmpty()) {
                    delay(nowPlayingDelayMs) // cancelled by the next change of the player
                    current.nowPlayingSent = true
                    send(nowPlayingTargets, current.snapshot(), "tell what is playing") { nowPlaying(it) }
                }

                val scrobbleTargets = targets.filter { it.scrobbles(chosen) }
                if (current.scrobbled || scrobbleTargets.isEmpty()) return@collectLatest
                val threshold = scrobbleThresholdMs(current.track.durationSeconds, chosen) ?: return@collectLatest
                delay((threshold - current.playedMs(clock())).coerceAtLeast(0))
                current.scrobbled = true
                send(scrobbleTargets, current.snapshot(), "send a scrobble") { scrobble(it) }
            }
        }

    /** The play the player is now on; a new one when the song or the play changed. */
    private fun follow(state: PlayerState): Play? {
        val now = clock()
        val old = play
        if (old != null && (old.number != state.playNumber || old.track.id != state.track?.id)) play = null
        val track = state.track ?: return null
        val current = play ?: Play(state.playNumber, track, unixSeconds()).also { play = it }
        current.setPlaying(state.status == PlaybackStatus.PLAYING, now)
        return current
    }

    /** Sends away from the collector, so that a pause does not cancel a request under way. */
    private fun send(
        to: List<ScrobbleTarget>,
        song: ScrobblePlay,
        what: String,
        action: suspend ScrobbleTarget.(ScrobblePlay) -> Unit,
    ) {
        for (target in to) {
            scope.launch {
                try {
                    target.action(song)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // The kind of error only: its message could quote the request.
                    Log.w("scrobble", "${target.name} did not take it ($what): ${error.javaClass.simpleName}")
                }
            }
        }
    }

    override fun close() {
        watching.cancel()
        scope.cancel()
    }
}

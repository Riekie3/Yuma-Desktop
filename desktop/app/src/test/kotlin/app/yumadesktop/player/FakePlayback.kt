/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import app.yumadesktop.stream.ResolvedStream
import app.yumadesktop.stream.StreamResolveException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** A player engine that plays nothing: it records what it was asked and moves only when told. */
class FakeEngine : PlayerEngine {
    data class Load(
        val id: String,
        val startMs: Long,
        val playWhenReady: Boolean,
    )

    override val status = MutableStateFlow(PlaybackStatus.IDLE)
    override val positionMs = MutableStateFlow(0L)
    override val durationMs = MutableStateFlow<Long?>(null)
    override val volume = MutableStateFlow(1f)
    override val speed = MutableStateFlow(1f)
    override val events = MutableSharedFlow<PlayerEvent>(extraBufferCapacity = 16)

    val loads = CopyOnWriteArrayList<Load>()
    val seeks = CopyOnWriteArrayList<Long>()

    @Volatile
    var stops = 0

    @Volatile
    var closed = false

    @Volatile
    var filters: List<String> = emptyList()

    override fun load(
        url: String,
        headers: Map<String, String>,
        startPositionMs: Long,
        playWhenReady: Boolean,
    ) {
        positionMs.value = startPositionMs
        durationMs.value = null
        status.value = if (playWhenReady) PlaybackStatus.PLAYING else PlaybackStatus.PAUSED
        loads += Load(url.substringAfterLast('/'), startPositionMs, playWhenReady)
    }

    /** The current track plays to its end. */
    fun finish() {
        status.value = PlaybackStatus.ENDED
        check(events.tryEmit(PlayerEvent.Ended))
    }

    fun fail() {
        status.value = PlaybackStatus.IDLE
        check(events.tryEmit(PlayerEvent.Error("broken")))
    }

    override fun play() {
        status.value = PlaybackStatus.PLAYING
    }

    override fun pause() {
        status.value = PlaybackStatus.PAUSED
    }

    override fun stop() {
        stops++
        status.value = PlaybackStatus.IDLE
        positionMs.value = 0
        durationMs.value = null
    }

    override fun seekTo(positionMs: Long) {
        seeks += positionMs
        this.positionMs.value = positionMs
    }

    override fun setVolume(volume: Float) {
        this.volume.value = volume
    }

    override fun setSpeed(speed: Float) {
        this.speed.value = speed
    }

    override fun setAudioFilters(filters: List<String>) {
        this.filters = filters
    }

    override fun close() {
        closed = true
    }
}

/** Streams whose address ends in the song id; a song can be held back or made to fail. */
class FakeStreams : StreamSource {
    val requests = CopyOnWriteArrayList<String>()
    val failures = ConcurrentHashMap<String, StreamResolveException.Reason>()
    val invalidated = CopyOnWriteArrayList<String>()
    private val gates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    /** Makes resolving [id] wait until [release]. */
    fun hold(id: String) {
        gates[id] = CompletableDeferred()
    }

    fun release(id: String) {
        gates.remove(id)?.complete(Unit)
    }

    override fun invalidate(videoId: String) {
        invalidated += videoId
    }

    override suspend fun resolve(videoId: String): ResolvedStream {
        requests += videoId
        gates[videoId]?.await()
        failures[videoId]?.let { throw StreamResolveException(it, "made to fail") }
        return ResolvedStream(
            videoId, "https://x.test/$videoId", emptyMap(), 251, "audio/webm", 150_000, 200_000, null,
            Long.MAX_VALUE, "TEST@1", "anon",
        )
    }
}

fun testTracks(names: String) = names.map { Track(it.toString(), "Song $it", "Artist $it", durationSeconds = 200) }

/** Waits (real time) until [condition] holds. */
fun waitFor(
    what: String,
    timeoutMs: Long = 5_000,
    condition: () -> Boolean,
) {
    val end = System.currentTimeMillis() + timeoutMs
    while (!condition()) {
        check(System.currentTimeMillis() < end) { "timed out waiting for $what" }
        Thread.sleep(5)
    }
}

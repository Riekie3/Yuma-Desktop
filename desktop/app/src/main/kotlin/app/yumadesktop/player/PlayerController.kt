/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.platform.Log
import app.yumadesktop.settings.AutoSkipNextOnErrorKey
import app.yumadesktop.settings.CrossfadeSecondsKey
import app.yumadesktop.settings.PlayerVolumeKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.stream.ResolvedStream
import app.yumadesktop.stream.StreamResolveException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.IdentityHashMap
import kotlin.math.roundToInt

/** Turns a song's YouTube id into something the engine can play. */
fun interface StreamSource {
    suspend fun resolve(videoId: String): ResolvedStream

    /** The address given for [videoId] did not work: the next [resolve] must fetch a new one. */
    fun invalidate(videoId: String) = Unit
}

/** Why a song could not be played, for the message on screen. */
enum class PlaybackProblem { BOT_CHECK, SIGN_IN_REQUIRED, UNAVAILABLE, NETWORK, NO_STREAM, PLAYER }

data class PlayerState(
    /** [PlaybackStatus.LOADING] also covers finding the song's stream. */
    val status: PlaybackStatus = PlaybackStatus.IDLE,
    /** Whether the user wants sound: true while a song loads, unless they pressed pause. */
    val playRequested: Boolean = false,
    val problem: PlaybackProblem? = null,
    /** The song in the player, if any. */
    val track: Track? = null,
    /** Goes up when a play begins; a retry or reconnect of the same play keeps it (for the history). */
    val playNumber: Int = 0,
) {
    /** True when the main button should offer "pause" rather than "play". */
    val showsPause: Boolean
        get() = playRequested && status != PlaybackStatus.IDLE && status != PlaybackStatus.ENDED
}

/**
 * Connects the [queue] to the player: finds the current song's stream, plays it, and moves on
 * when it ends. Every action returns at once, so it is safe to call from the UI thread.
 *
 * The engine is only created (loading libmpv) when the first song is played.
 * With crossfade on, a second engine is made at the first fade: it starts the next song quietly
 * while the first fades out, and from then on the two take turns.
 * Reorder, shuffle and repeat can be changed on [queue] directly; actions that change which
 * song is playing go through this class.
 */
class PlayerController(
    private val streams: StreamSource,
    private val engineFactory: () -> PlayerEngine,
    private val settings: SettingsStore? = null,
    val queue: QueueManager = QueueManager(),
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val notices: Notices? = null,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val engineMutex = Mutex()
    private val lock = Any()

    // Guarded by [lock].
    private var engine: PlayerEngine? = null
    private var loadJob: Job? = null
    private var generation = 0
    private var resolving = false
    private var playRequested = false
    private var problem: PlaybackProblem? = null
    private var volumeChosen = false
    private var volumeBeforeMute = 1f
    private var saveVolumeJob: Job? = null
    private var userSeeks = 0
    private var playNumber = 0

    /** A restored song waiting for "play": where it will start. */
    private var waitingAtMs: Long? = null
    private var fade = 1f
    private var onSongEndPause: (() -> Unit)? = null
    private var audioOptions = AudioOptions()
    private var loudnessDb: Double? = null

    /** The filters each engine has, so only a change is sent. */
    private val appliedFilters = IdentityHashMap<PlayerEngine, List<String>>()

    /** Crossfade: the engine waiting for the next fade, the one fading out now, and the fade. */
    private var spare: PlayerEngine? = null
    private var fadingOut: PlayerEngine? = null
    private var fadeJob: Job? = null
    private var crossfadeMs = 0L
    private var crossfadedFor = -1
    private var preloadedFor = -1
    private var skipOnError = true
    private var retried = false
    private var songsSkippedInRow = 0
    private var loadStartMs = 0L
    private var lastPlayedMs = 0L

    private var queueCount = 0

    /** The last song of the queue finished, so songs that arrive now are played. */
    private var ranOut = false

    /** Ids of disliked songs: the queue passes over them. Guarded by [lock]. */
    private var disliked: Set<String> = emptySet()
    private val passedOver: (Track) -> Boolean = { it.id in disliked }

    private val mutableState = MutableStateFlow(PlayerState())
    private val mutablePosition = MutableStateFlow(0L)
    private val mutableDuration = MutableStateFlow<Long?>(null)
    private val mutableVolume = MutableStateFlow(1f)
    private val mutableSpeed = MutableStateFlow(1f)

    val state: StateFlow<PlayerState> = mutableState.asStateFlow()
    val positionMs: StateFlow<Long> = mutablePosition.asStateFlow()

    /** Length of the current song, or null while unknown. */
    val durationMs: StateFlow<Long?> = mutableDuration.asStateFlow()

    /** 0.0 (silent) to 1.0 (full). */
    val volume: StateFlow<Float> = mutableVolume.asStateFlow()

    /** 1.0 is normal; kept from song to song until the app is closed. */
    val speed: StateFlow<Float> = mutableSpeed.asStateFlow()

    /** Goes up every time a song is started (also the same one again). */
    val loadNumber: Int get() = synchronized(lock) { generation }

    /** Goes up every time the user moves to another place in the song. */
    val userSeekCount: Int get() = synchronized(lock) { userSeeks }

    init {
        settings?.let { store ->
            // A changed sound setting applies to the playing song at once.
            scope.launch {
                store.data.map(AudioOptions::from).distinctUntilChanged().collect { chosen ->
                    synchronized(lock) {
                        audioOptions = chosen
                        applyFilters()
                    }
                }
            }
            scope.launch {
                store.observe(AutoSkipNextOnErrorKey, true).collect { synchronized(lock) { skipOnError = it } }
            }
            scope.launch {
                store.observe(CrossfadeSecondsKey, 0).collect { synchronized(lock) { crossfadeMs = it.coerceIn(0, MAX_CROSSFADE_SECONDS) * 1000L } }
            }
            scope.launch {
                val saved = store.get(PlayerVolumeKey) ?: return@launch
                synchronized(lock) {
                    if (!volumeChosen) applyVolume(saved)
                }
            }
        }
    }

    /** The queue and the place in the song, to be saved. */
    fun savedQueue(): SavedQueue =
        synchronized(lock) {
            // After the end of the last song, the next start begins it again.
            val ended = mutableState.value.status == PlaybackStatus.ENDED
            queue.save().copy(positionMs = if (ended) 0 else mutablePosition.value)
        }

    /**
     * Brings back a saved queue, paused where it was; nothing is loaded until "play". Does
     * nothing (and returns false) when a song has been chosen meanwhile.
     */
    fun restore(saved: SavedQueue): Boolean =
        synchronized(lock) {
            if (playNumber > 0 || queue.state.value.current != null) return@synchronized false
            queueCount++
            queue.restore(saved)
            if (queue.state.value.current != null) {
                val start = saved.positionMs.coerceAtLeast(0)
                waitingAtMs = start
                lastPlayedMs = start
                mutablePosition.value = start
                mutableDuration.value = knownDuration()
            }
            publish()
            true
        }

    /**
     * The disliked songs. A song that becomes disliked while it plays (or is about to) is left
     * for the next one; with none left, playback pauses.
     */
    fun setDisliked(ids: Set<String>) =
        synchronized(lock) {
            val added = ids - disliked
            disliked = ids
            val current = queue.state.value.current ?: return@synchronized
            if (current.track.id !in added) return@synchronized
            val status = mutableState.value.status
            // A restored or finished song is not playing, so nothing has to move.
            val open = resolving || (status != PlaybackStatus.IDLE && status != PlaybackStatus.ENDED)
            if (!open) return@synchronized
            val playing = playRequested
            if (queue.next(passedOver) != null) {
                songsSkippedInRow = 0
                loadCurrent(play = playing)
            } else if (playing) {
                togglePlayPause()
            }
        }

    /**
     * Replaces the queue with [tracks] and plays the one at [startIndex]: the one the user picked.
     * Without it ([FROM_START]) the first song that is not disliked plays.
     */
    fun play(
        tracks: List<Track>,
        startIndex: Int = FROM_START,
    ) = synchronized(lock) {
        queueCount++
        val start = if (startIndex == FROM_START) tracks.indexOfFirst { !passedOver(it) } else startIndex
        queue.setQueue(tracks, start.coerceAtLeast(0))
        songsSkippedInRow = 0
        loadCurrent()
    }

    /** Goes up every time the queue is replaced. */
    val queueNumber: Int get() = synchronized(lock) { queueCount }

    /** [play], only if the queue is still the one numbered [number]. Returns the new number. */
    fun playIfUnchanged(
        number: Int,
        tracks: List<Track>,
        startIndex: Int = FROM_START,
    ): Int? =
        synchronized(lock) {
            if (queueCount != number) return@synchronized null
            play(tracks, startIndex)
            queueCount
        }

    /** Adds songs to the end of the queue; with nothing queued, they start playing. */
    fun addToQueue(tracks: List<Track>) =
        synchronized(lock) {
            if (tracks.isEmpty()) return@synchronized
            if (queue.state.value.current == null) {
                play(tracks)
            } else {
                queue.add(tracks)
                publish()
            }
        }

    /** Adds to the end, only if the queue is still the one numbered [number]. */
    fun addToQueue(
        tracks: List<Track>,
        number: Int,
    ): Boolean =
        synchronized(lock) {
            if (queueCount != number) return@synchronized false
            queue.add(tracks)
            publish()
            true
        }

    /**
     * Adds songs like the ones queued to the end, only if the queue is still the one numbered
     * [number]; songs already in it and disliked ones are left out. When the last song has
     * already finished, the first new one plays. Returns how many were added.
     */
    fun addSimilar(
        tracks: List<Track>,
        number: Int,
    ): Int =
        synchronized(lock) {
            if (queueCount != number) return@synchronized 0
            val queued = queue.state.value.entries.mapTo(HashSet()) { it.track.id }
            val fresh = tracks.filter { queued.add(it.id) && !passedOver(it) }
            if (fresh.isEmpty()) return@synchronized 0
            queue.add(fresh)
            if (ranOut && queue.next(passedOver) != null) {
                songsSkippedInRow = 0
                loadCurrent()
            } else {
                publish()
            }
            fresh.size
        }

    /** Puts songs right after the playing one; with nothing queued, they start playing. */
    fun playNext(tracks: List<Track>) =
        synchronized(lock) {
            if (tracks.isEmpty()) return@synchronized
            if (queue.state.value.current == null) {
                play(tracks)
            } else {
                queue.playNext(tracks)
                publish()
            }
        }

    fun togglePlayPause() =
        synchronized(lock) {
            if (queue.state.value.current == null) return@synchronized
            val status = mutableState.value.status
            when {
                resolving -> playRequested = !playRequested
                // Stopped, finished or failed: start the current song (again).
                status == PlaybackStatus.IDLE || status == PlaybackStatus.ENDED -> {
                    val failed = problem != null
                    if (failed) queue.state.value.current?.let { streams.invalidate(it.track.id) }
                    songsSkippedInRow = 0
                    loadCurrent(startMs = waitingAtMs ?: 0, samePlay = failed)
                    return@synchronized
                }
                playRequested -> {
                    playRequested = false
                    endFade()
                    engine?.pause()
                }
                else -> {
                    playRequested = true
                    engine?.play()
                }
            }
            publish()
        }

    /** Plays if paused; does nothing when already playing. */
    fun resume() =
        synchronized(lock) {
            if (!mutableState.value.showsPause) togglePlayPause()
        }

    /** Pauses if playing (or about to play). */
    fun pause() =
        synchronized(lock) {
            if (mutableState.value.showsPause) togglePlayPause()
        }

    /** Opens the playing (or paused) song again where it is, after the network settings changed. */
    fun reload() =
        synchronized(lock) {
            val status = mutableState.value.status
            val open = resolving || (status != PlaybackStatus.IDLE && status != PlaybackStatus.ENDED)
            if (queue.state.value.current == null || !open) return@synchronized
            songsSkippedInRow = 0
            loadCurrent(startMs = lastPlayedMs, play = playRequested, samePlay = true)
        }

    fun next() =
        synchronized(lock) {
            if (queue.next(passedOver) != null) {
                songsSkippedInRow = 0
                loadCurrent()
            }
        }

    /** Goes back to the start of the song, or to the previous song when it has only just begun. */
    fun previous() =
        synchronized(lock) {
            val songs = queue.state.value
            if (songs.current == null) return@synchronized
            if (mutablePosition.value > RESTART_AFTER_MS || queue.previous(passedOver) == null) {
                seekTo(0)
            } else {
                songsSkippedInRow = 0
                loadCurrent()
            }
        }

    /** Plays a song that is already in the queue. */
    fun select(key: Long) =
        synchronized(lock) {
            if (queue.select(key) != null) {
                songsSkippedInRow = 0
                loadCurrent()
            }
        }

    /** Takes a song out of the queue. Removing the playing song moves on to the following one. */
    fun remove(key: Long) =
        synchronized(lock) {
            val wasCurrent = queue.state.value.current?.key == key
            val following = queue.remove(key)
            if (!wasCurrent) return@synchronized
            if (following != null && passedOver(following.track)) queue.next(passedOver)
            if (following != null) loadCurrent(play = playRequested) else stopPlayback()
        }

    fun seekTo(positionMs: Long) =
        synchronized(lock) {
            if (queue.state.value.current == null || resolving) return@synchronized
            val target = positionMs.coerceAtLeast(0)
            val current = engine
            val status = mutableState.value.status
            userSeeks++
            if (waitingAtMs != null) {
                // Moving in a restored song does not start it.
                waitingAtMs = target
                lastPlayedMs = target
                mutablePosition.value = target
            } else if (current == null || status == PlaybackStatus.IDLE || status == PlaybackStatus.ENDED) {
                loadCurrent(startMs = target, samePlay = status != PlaybackStatus.ENDED)
            } else {
                mutablePosition.value = target
                lastPlayedMs = target
                loadStartMs = target
                current.seekTo(target)
            }
        }

    /**
     * Jumps over the part of [videoId] from [startMs] to [endMs], but only if that song is
     * playing inside it right now. Checked here, so a jump can never land in another song.
     * Not counted as a user seek. Returns true when it jumped.
     */
    fun skipPart(
        videoId: String,
        startMs: Long,
        endMs: Long,
    ): Boolean =
        synchronized(lock) {
            val current = engine ?: return@synchronized false
            if (resolving || queue.state.value.current?.track?.id != videoId) return@synchronized false
            if (current.status.value != PlaybackStatus.PLAYING) return@synchronized false
            val position = mutablePosition.value
            val target = mutableDuration.value?.let { minOf(endMs, it) } ?: endMs
            // Not worth a jump when almost past it.
            if (position < startMs || target - position < MIN_SKIP_MS) return@synchronized false
            mutablePosition.value = target
            current.seekTo(target)
            true
        }

    /** Moves forward or (negative) back in the song. */
    fun seekBy(deltaMs: Long) =
        synchronized(lock) {
            val end = mutableDuration.value ?: Long.MAX_VALUE
            seekTo((mutablePosition.value + deltaMs).coerceIn(0, end))
        }

    /** Turns the volume up or (negative) down. */
    fun changeVolume(delta: Float) =
        synchronized(lock) {
            // Rounded to whole percents, so repeated steps reach exactly 0 and 100.
            setVolume((((mutableVolume.value + delta) * 100).roundToInt() / 100f))
        }

    /** Plays faster or slower, between [MIN_SPEED] and [MAX_SPEED]; the pitch stays the same. */
    fun setSpeed(speed: Float) =
        synchronized(lock) {
            val value = speed.coerceIn(MIN_SPEED, MAX_SPEED)
            mutableSpeed.value = value
            for (each in listOfNotNull(engine, fadingOut, spare)) each.setSpeed(value)
        }

    /** Turns the sound down for a while (the sleep timer) without changing the chosen volume. 1 = not at all. */
    fun setFade(factor: Float) =
        synchronized(lock) {
            fade = factor.coerceIn(0f, 1f)
            // During a crossfade the next step of the fade uses the new level.
            if (fadingOut == null) engine?.setVolume(mutableVolume.value * fade)
        }

    /**
     * Makes the end of the playing song pause: the following song is loaded but not started.
     * [onPaused] is called when that happens (once; it must return at once). Null cancels.
     */
    fun pauseWhenSongEnds(onPaused: (() -> Unit)?) =
        synchronized(lock) {
            onSongEndPause = onPaused
        }

    fun setVolume(volume: Float) =
        synchronized(lock) {
            volumeChosen = true
            applyVolume(volume)
            saveVolume()
        }

    /** Silences the player, or brings back the volume it had before. */
    fun toggleMute() =
        synchronized(lock) {
            val now = mutableVolume.value
            if (now > 0f) {
                volumeBeforeMute = now
                setVolume(0f)
            } else {
                setVolume(volumeBeforeMute)
            }
        }

    override fun close() {
        scope.cancel()
        synchronized(lock) { listOfNotNull(engine, fadingOut, spare) }.forEach { it.close() }
    }

    /** Must be called holding [lock]. Only tells the player when something changed. */
    private fun applyFilters() {
        val player = engine ?: return
        val filters = audioFilters(audioOptions, loudnessDb)
        if (filters == (appliedFilters[player] ?: emptyList<String>())) return
        appliedFilters[player] = filters
        Log.i(TAG, "Sound filters: ${filters.ifEmpty { listOf("none") }.joinToString()}")
        player.setAudioFilters(filters)
    }

    private fun applyVolume(volume: Float) {
        val value = volume.coerceIn(0f, 1f)
        mutableVolume.value = value
        if (fadingOut == null) engine?.setVolume(value * fade)
    }

    /** Saves the volume once it has stopped changing (a drag changes it many times a second). */
    private fun saveVolume() {
        val store = settings ?: return
        saveVolumeJob?.cancel()
        saveVolumeJob =
            scope.launch {
                delay(SAVE_VOLUME_AFTER_MS)
                store.set(PlayerVolumeKey, mutableVolume.value)
            }
    }

    /** Must be called holding [lock]. */
    private fun loadCurrent(
        startMs: Long = 0,
        play: Boolean = true,
        retry: Boolean = false,
        samePlay: Boolean = retry,
        crossfade: Boolean = false,
    ) {
        val entry = queue.state.value.current ?: return
        ranOut = false
        waitingAtMs = null
        if (!samePlay) playNumber++
        retried = retry
        loadStartMs = startMs
        lastPlayedMs = startMs
        val mine = ++generation
        loadJob?.cancel()
        resolving = true
        playRequested = play
        problem = null
        if (crossfade && engine != null) {
            // The playing song keeps going and fades out; the next one starts on the other engine.
            endFade()
            fadingOut = engine
            engine = spare
            spare = null
        } else {
            endFade()
            engine?.stop() // the previous song goes quiet at once
        }
        mutablePosition.value = startMs
        mutableDuration.value = knownDuration()
        publish()
        loadJob =
            scope.launch {
                try {
                    val player = engine()
                    val stream = streams.resolve(entry.track.id)
                    synchronized(lock) {
                        if (mine != generation) return@launch
                        resolving = false
                        loudnessDb = stream.loudnessDb
                        applyFilters() // set before loading, so the song starts at its level
                        val outgoing = fadingOut
                        if (outgoing != null) player.setVolume(0f)
                        player.load(stream.url, stream.headers, startMs, playRequested)
                        if (outgoing != null) startFade(player, outgoing, mine)
                        publish()
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "${entry.track.id}: could not start: ${error.message}")
                    fail(mine, problemFor(error))
                }
            }
    }

    /**
     * Turns the volume of the incoming song up and of the outgoing one down, in steps, over the
     * crossfade length. The two always add up to the chosen volume (no louder middle).
     */
    private fun startFade(
        incoming: PlayerEngine,
        outgoing: PlayerEngine,
        mine: Int,
    ) {
        val length = crossfadeMs.coerceAtLeast(FADE_STEP_MS)
        Log.i(TAG, "Crossfade over ${length / 1000} s")
        fadeJob =
            scope.launch {
                // By the clock, so the fade takes its length however late each step wakes up.
                val began = System.nanoTime()
                while (true) {
                    delay(FADE_STEP_MS)
                    val share = ((System.nanoTime() - began) / 1_000_000f / length).coerceAtMost(1f)
                    synchronized(lock) {
                        if (mine != generation || fadingOut !== outgoing) return@launch
                        val full = mutableVolume.value * fade
                        // Down first, then up: never louder than chosen, even between the two.
                        outgoing.setVolume(full * (1f - share))
                        incoming.setVolume(full * share)
                    }
                    if (share >= 1f) break
                }
                synchronized(lock) { if (fadingOut === outgoing) endFade() }
            }
    }

    /**
     * Ends a crossfade at once: the outgoing song stops and the playing one gets the full volume.
     * Must be called holding [lock].
     */
    private fun endFade() {
        val outgoing = fadingOut ?: return
        fadeJob?.cancel()
        fadeJob = null
        fadingOut = null
        outgoing.stop()
        spare = outgoing
        engine?.setVolume(mutableVolume.value * fade)
    }

    /**
     * Starts the crossfade when the song is that close to its end, and gets the next song's
     * address a little earlier, so the next song can start at once. Must be called holding [lock].
     */
    private fun maybeCrossfade(position: Long) {
        val length = crossfadeMs
        if (length <= 0 || fadingOut != null || resolving || problem != null || !playRequested) return
        // "Pause when the song ends" (sleep timer) wants the end, not a fade.
        if (onSongEndPause != null) return
        if (engine?.status?.value != PlaybackStatus.PLAYING) return
        val duration = mutableDuration.value ?: return
        val songs = queue.state.value
        if (!songs.hasNext || songs.repeat == RepeatMode.ONE) return
        // Short songs play whole.
        if (duration < length * 2 + MIN_FADED_SONG_MS) return
        val left = ((duration - position) / mutableSpeed.value).toLong()
        if (left <= length + PRELOAD_AHEAD_MS && preloadedFor != generation) {
            preloadedFor = generation
            val next = queue.peekNext(passedOver)
            next?.let { entry -> scope.launch { runCatching { streams.resolve(entry.track.id) } } }
        }
        // A little early: the next song needs a moment to open before it sounds.
        if (left > length + FADE_START_LEAD_MS || crossfadedFor == generation) return
        crossfadedFor = generation
        if (queue.onTrackEnded(passedOver) == null) return
        Log.i(TAG, "Crossfading into the next song")
        songsSkippedInRow = 0
        loadCurrent(crossfade = true)
    }

    /** Must be called holding [lock]. */
    private fun stopPlayback() {
        ranOut = false
        waitingAtMs = null
        generation++
        loadJob?.cancel()
        resolving = false
        playRequested = false
        problem = null
        endFade()
        engine?.stop()
        mutablePosition.value = 0
        mutableDuration.value = knownDuration()
        publish()
    }

    private fun fail(
        loadGeneration: Int,
        why: PlaybackProblem,
    ) = synchronized(lock) {
        if (loadGeneration != generation) return@synchronized
        resolving = false
        onFailure(why)
    }

    /**
     * The current song could not be played. Tries once more with a new address; if that fails
     * too, goes on to the next song (when that setting is on). Must be called holding [lock].
     */
    private fun onFailure(why: PlaybackProblem) {
        val track = queue.state.value.current?.track ?: return
        if (!retried && why in WORTH_RETRYING) {
            Log.i(TAG, "${track.id}: trying again with a new address, from ${lastPlayedMs / 1000} s")
            streams.invalidate(track.id)
            loadCurrent(startMs = lastPlayedMs, play = playRequested, retry = true)
            return
        }
        // A bot check stops every song, and after a few failures in a row something bigger is wrong.
        val skip =
            skipOnError && playRequested && why != PlaybackProblem.BOT_CHECK &&
                songsSkippedInRow < MAX_SKIPS_IN_ROW && queue.state.value.hasNext
        if (skip && queue.next(passedOver) != null) {
            songsSkippedInRow++
            Log.w(TAG, "${track.id}: gave up ($why), skipping to the next song")
            notices?.show(Notice.SongSkipped(track.title))
            loadCurrent()
            return
        }
        Log.w(TAG, "${track.id}: gave up ($why)")
        playRequested = false
        problem = why
        endFade()
        engine?.stop()
        publish()
    }

    private suspend fun engine(): PlayerEngine =
        engineMutex.withLock {
            synchronized(lock) { engine } ?: run {
                // Not cancellable: a half-made engine would be lost.
                val created = withContext(NonCancellable + Dispatchers.IO) { engineFactory() }
                attach(created)
                created
            }
        }

    private fun attach(created: PlayerEngine) {
        synchronized(lock) {
            engine = created
            created.setVolume(mutableVolume.value * fade)
            created.setSpeed(mutableSpeed.value)
        }
        // Subscribes before returning, so no event of the first song is missed.
        // Each engine reports only while it is the one playing the current song.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { created.events.collect { onEvent(created, it) } }
        scope.launch {
            created.status.collect { status ->
                synchronized(lock) {
                    if (created === engine) publish()
                    // The outgoing song ran out before the fade was over: the new one gets its full volume.
                    if (created === fadingOut && status == PlaybackStatus.ENDED) endFade()
                }
            }
        }
        scope.launch {
            created.positionMs.collect {
                synchronized(lock) {
                    if (created !== engine || resolving || problem != null) return@synchronized
                    // The newest, not the collected one: a jump may have happened while waiting
                    // for the lock, and the older place must not undo it.
                    val position = created.positionMs.value
                    mutablePosition.value = position
                    // A failing player reports 0: remember where the song really was.
                    if (position > 0) lastPlayedMs = position
                    if (position - loadStartMs >= PLAYING_WELL_MS) {
                        // This song works: a later failure gets its own second try.
                        retried = false
                        songsSkippedInRow = 0
                    }
                    maybeCrossfade(position)
                }
            }
        }
        scope.launch {
            created.durationMs.collect { duration ->
                synchronized(lock) { if (created === engine && !resolving) mutableDuration.value = duration ?: knownDuration() }
            }
        }
    }

    private fun onEvent(
        from: PlayerEngine,
        event: PlayerEvent,
    ) = synchronized(lock) {
            // About a song that has been replaced, or the one fading out.
            if (resolving || from !== engine) return@synchronized
            when (event) {
                PlayerEvent.Ended -> {
                    val sleeping = onSongEndPause
                    onSongEndPause = null
                    if (queue.onTrackEnded(passedOver) != null) {
                        loadCurrent(play = sleeping == null)
                    } else {
                        // Not when the sleep timer was waiting for this song to end.
                        ranOut = sleeping == null
                        playRequested = false
                        publish()
                    }
                    sleeping?.invoke()
                }
                is PlayerEvent.Error ->
                    if (event.trackFailed) onFailure(PlaybackProblem.PLAYER)
            }
        }

    /** Must be called holding [lock]. */
    private fun publish() {
        val status =
            when {
                resolving -> PlaybackStatus.LOADING
                problem != null -> PlaybackStatus.IDLE
                else -> engine?.status?.value ?: PlaybackStatus.IDLE
            }
        mutableState.value = PlayerState(status, playRequested, problem, queue.state.value.current?.track, playNumber)
    }

    private fun knownDuration(): Long? =
        queue.state.value.current
            ?.track
            ?.durationSeconds
            ?.times(1000L)

    private fun problemFor(error: Exception): PlaybackProblem =
        when ((error as? StreamResolveException)?.reason) {
            StreamResolveException.Reason.BOT_CHECK -> PlaybackProblem.BOT_CHECK
            StreamResolveException.Reason.SIGN_IN_REQUIRED -> PlaybackProblem.SIGN_IN_REQUIRED
            StreamResolveException.Reason.UNAVAILABLE -> PlaybackProblem.UNAVAILABLE
            StreamResolveException.Reason.NETWORK -> PlaybackProblem.NETWORK
            StreamResolveException.Reason.NO_STREAM -> PlaybackProblem.NO_STREAM
            null -> PlaybackProblem.PLAYER
        }

    companion object {
        private const val TAG = "playback"

        /** "Previous" restarts the song once it has played this long. */
        const val RESTART_AFTER_MS = 3_000L
        private const val SAVE_VOLUME_AFTER_MS = 500L
        private const val MIN_SKIP_MS = 100L

        /** A song that played this long without trouble counts as working. */
        const val PLAYING_WELL_MS = 5_000L

        /** As a start index: no particular song was picked. */
        const val FROM_START = -1
        const val MAX_SKIPS_IN_ROW = 3
        private val WORTH_RETRYING =
            setOf(PlaybackProblem.NETWORK, PlaybackProblem.NO_STREAM, PlaybackProblem.PLAYER)
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 2f

        const val MAX_CROSSFADE_SECONDS = 12
        private const val FADE_STEP_MS = 50L
        private const val FADE_START_LEAD_MS = 400L

        /** The next song's address is fetched this long before the fade. */
        private const val PRELOAD_AHEAD_MS = 20_000L

        /** A song must be at least this much longer than two fades to be faded. */
        private const val MIN_FADED_SONG_MS = 10_000L
    }
}

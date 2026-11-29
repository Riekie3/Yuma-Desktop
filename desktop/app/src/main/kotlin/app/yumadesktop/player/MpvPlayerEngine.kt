/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import app.yumadesktop.platform.Log
import app.yumadesktop.player.MpvLibrary.Companion.END_FILE_ERROR_OFFSET
import app.yumadesktop.player.MpvLibrary.Companion.END_FILE_REASON_OFFSET
import app.yumadesktop.player.MpvLibrary.Companion.END_REASON_EOF
import app.yumadesktop.player.MpvLibrary.Companion.END_REASON_ERROR
import app.yumadesktop.player.MpvLibrary.Companion.EVENT_DATA_OFFSET
import app.yumadesktop.player.MpvLibrary.Companion.EVENT_END_FILE
import app.yumadesktop.player.MpvLibrary.Companion.EVENT_FILE_LOADED
import app.yumadesktop.player.MpvLibrary.Companion.EVENT_ID_OFFSET
import app.yumadesktop.player.MpvLibrary.Companion.EVENT_LOG_MESSAGE
import app.yumadesktop.player.MpvLibrary.Companion.EVENT_NONE
import app.yumadesktop.player.MpvLibrary.Companion.EVENT_PROPERTY_CHANGE
import app.yumadesktop.player.MpvLibrary.Companion.EVENT_SHUTDOWN
import app.yumadesktop.player.MpvLibrary.Companion.EVENT_START_FILE
import app.yumadesktop.player.MpvLibrary.Companion.FORMAT_DOUBLE
import app.yumadesktop.player.MpvLibrary.Companion.FORMAT_FLAG
import app.yumadesktop.player.MpvLibrary.Companion.LOG_LEVEL_OFFSET
import app.yumadesktop.player.MpvLibrary.Companion.LOG_PREFIX_OFFSET
import app.yumadesktop.player.MpvLibrary.Companion.LOG_TEXT_OFFSET
import app.yumadesktop.player.MpvLibrary.Companion.PROPERTY_DATA_OFFSET
import app.yumadesktop.player.MpvLibrary.Companion.PROPERTY_FORMAT_OFFSET
import com.sun.jna.Pointer
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * [PlayerEngine] on libmpv (decided in task 0.6). One thread waits for mpv's events and turns
 * them into flows; a second thread sends the commands in order, so callers never wait on mpv.
 *
 * @param audioOutput mpv's `ao` option: `wasapi` for speakers, `null` for silent tests.
 */
class MpvPlayerEngine private constructor(
    private val mpv: MpvLibrary,
    private val ctx: Pointer,
) : PlayerEngine {
    private val mutableStatus = MutableStateFlow(PlaybackStatus.IDLE)
    private val mutablePosition = MutableStateFlow(0L)
    private val mutableDuration = MutableStateFlow<Long?>(null)
    private val mutableVolume = MutableStateFlow(1f)
    private val mutableSpeed = MutableStateFlow(1f)
    private val mutableEvents =
        MutableSharedFlow<PlayerEvent>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    override val status: StateFlow<PlaybackStatus> = mutableStatus.asStateFlow()
    override val positionMs: StateFlow<Long> = mutablePosition.asStateFlow()
    override val durationMs: StateFlow<Long?> = mutableDuration.asStateFlow()
    override val volume: StateFlow<Float> = mutableVolume.asStateFlow()
    override val speed: StateFlow<Float> = mutableSpeed.asStateFlow()
    override val events: SharedFlow<PlayerEvent> = mutableEvents.asSharedFlow()

    // What mpv last reported; the status is worked out from these (see updateStatus).
    private val lock = Any()
    private var loading = false
    private var ended = false
    private var idle = true
    private var paused = false
    private var waitingForData = false

    /** Set by [stop] until the next [load]: late reports about the old song are ignored. */
    @Volatile
    private var stopped = false
    private var lastTrack: Pair<String, Map<String, String>>? = null

    /** Last warning from mpv for the current track, added to error messages. */
    @Volatile
    private var lastProblem: String? = null

    @Volatile
    private var closed = false

    private val commands: ExecutorService =
        Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "mpv-commands").apply { isDaemon = true } }
    private val eventThread = Thread(::eventLoop, "mpv-events").apply { isDaemon = true }

    init {
        observe(PROP_TIME_POS, FORMAT_DOUBLE)
        observe(PROP_DURATION, FORMAT_DOUBLE)
        observe(PROP_PAUSE, FORMAT_FLAG)
        observe(PROP_IDLE, FORMAT_FLAG)
        observe(PROP_PAUSED_FOR_CACHE, FORMAT_FLAG)
        observe(PROP_VOLUME, FORMAT_DOUBLE)
        observe(PROP_SPEED, FORMAT_DOUBLE)
        mpv.mpv_request_log_messages(ctx, "warn")
        eventThread.start()
    }

    override fun load(
        url: String,
        headers: Map<String, String>,
        startPositionMs: Long,
        playWhenReady: Boolean,
    ) {
        synchronized(lock) {
            loading = true
            ended = false
            stopped = false
            lastTrack = url to headers
            updateStatus()
        }
        mutablePosition.value = startPositionMs.coerceAtLeast(0)
        mutableDuration.value = null
        send {
            lastProblem = null
            command("change-list", "http-header-fields", "clr", "")
            headers.forEach { (name, value) ->
                // "append" adds one entry as it is, so commas inside values are safe.
                command("change-list", "http-header-fields", "append", "$name: $value")
            }
            setProperty(PROP_PAUSE, if (playWhenReady) "no" else "yes")
            val options = if (startPositionMs > 0) "start=" + seconds(startPositionMs) else ""
            if (command("loadfile", url, "replace", "-1", options) < 0) {
                synchronized(lock) {
                    loading = false
                    updateStatus()
                }
            }
        }
    }

    override fun play() {
        val again = synchronized(lock) { if (ended) lastTrack else null }
        if (again != null) {
            // Play again from the start after the end, like other players do.
            load(again.first, again.second)
        } else {
            send { setProperty(PROP_PAUSE, "no") }
        }
    }

    override fun pause() = send { setProperty(PROP_PAUSE, "yes") }

    override fun stop() {
        // Reset here, not on the command thread: a load() right after stop() must not be undone.
        synchronized(lock) {
            loading = false
            ended = false
            stopped = true
            lastTrack = null
            updateStatus()
        }
        mutablePosition.value = 0
        mutableDuration.value = null
        send { command("stop") }
    }

    override fun seekTo(positionMs: Long) {
        val target = positionMs.coerceAtLeast(0)
        mutablePosition.value = target // the seek bar should not jump back while mpv seeks
        send { command("seek", seconds(target), "absolute", "exact") }
    }

    override fun setVolume(volume: Float) {
        val value = volume.coerceIn(0f, 1f)
        send { setProperty(PROP_VOLUME, String.format(Locale.ROOT, "%.1f", value * 100)) }
    }

    override fun setSpeed(speed: Float) {
        val value = speed.coerceIn(0.25f, 4f)
        send { setProperty(PROP_SPEED, String.format(Locale.ROOT, "%.3f", value)) }
    }

    override fun setAudioFilters(filters: List<String>) {
        // Each filter goes to FFmpeg through mpv's "lavfi" bridge; brackets keep its own commas.
        val chain = filters.filter { it.isNotBlank() }.joinToString(",") { "lavfi=[${it.trim()}]" }
        send {
            // The "af" command (unlike setting the property) keeps the old chain when the new one fails.
            val result = if (chain.isEmpty()) command("af", "clr", "") else command("af", "set", chain)
            if (result < 0) {
                Log.w(TAG, "Audio filters refused: $chain (${mpv.mpv_error_string(result)})")
                val message = "Audio filter not accepted: ${mpv.mpv_error_string(result)}"
                mutableEvents.tryEmit(PlayerEvent.Error(message, trackFailed = false))
            }
        }
    }

    /** For tests and diagnostics: reads an mpv property as text. Blocks briefly; not for the UI thread. */
    internal fun readProperty(name: String): String? {
        if (closed) return null
        val pointer = mpv.mpv_get_property_string(ctx, name) ?: return null
        return try {
            pointer.getString(0, "UTF-8")
        } finally {
            mpv.mpv_free(pointer)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        commands.shutdown()
        commands.awaitTermination(2, TimeUnit.SECONDS)
        mpv.mpv_wakeup(ctx)
        eventThread.join(2_000)
        mpv.mpv_terminate_destroy(ctx)
        mutableStatus.value = PlaybackStatus.IDLE
    }

    private fun send(action: () -> Unit) {
        if (closed) return
        runCatching {
            commands.execute {
                if (closed) return@execute
                try {
                    action()
                } catch (error: Throwable) {
                    Log.e(TAG, "Player command failed", error)
                }
            }
        }
    }

    private fun command(vararg args: String): Int {
        val result = mpv.mpv_command(ctx, arrayOf(*args, null))
        if (result < 0) Log.w(TAG, "Command ${args.first()} failed: ${mpv.mpv_error_string(result)}")
        return result
    }

    private fun setProperty(
        name: String,
        value: String,
    ) {
        val result = mpv.mpv_set_property_string(ctx, name, value)
        if (result < 0) Log.w(TAG, "Setting $name=$value failed: ${mpv.mpv_error_string(result)}")
    }

    private fun observe(
        name: String,
        format: Int,
    ) {
        check(mpv.mpv_observe_property(ctx, 0, name, format) >= 0) { "Cannot watch $name" }
    }

    private fun eventLoop() {
        while (!closed) {
            try {
                val event = mpv.mpv_wait_event(ctx, -1.0)
                when (event.getInt(EVENT_ID_OFFSET)) {
                    EVENT_NONE -> Unit // woken up by close()
                    EVENT_SHUTDOWN -> return
                    EVENT_PROPERTY_CHANGE -> onPropertyChange(event.getPointer(EVENT_DATA_OFFSET))
                    EVENT_START_FILE -> Unit
                    EVENT_FILE_LOADED ->
                        synchronized(lock) {
                            loading = false
                            updateStatus()
                        }
                    EVENT_END_FILE -> onEndFile(event.getPointer(EVENT_DATA_OFFSET))
                    EVENT_LOG_MESSAGE -> onLog(event.getPointer(EVENT_DATA_OFFSET))
                }
            } catch (error: Throwable) {
                Log.e(TAG, "Player event failed", error)
            }
        }
    }

    private fun onPropertyChange(property: Pointer) {
        val name = property.getPointer(0).getString(0, "UTF-8")
        val format = property.getInt(PROPERTY_FORMAT_OFFSET)
        val data = property.getPointer(PROPERTY_DATA_OFFSET)
        val double = if (format == FORMAT_DOUBLE && data != null) data.getDouble(0) else null
        val flag = if (format == FORMAT_FLAG && data != null) data.getInt(0) != 0 else null
        when (name) {
            PROP_TIME_POS ->
                if (double != null && !stopped) mutablePosition.value = (double * 1000).toLong().coerceAtLeast(0)
            PROP_DURATION -> mutableDuration.value = double?.takeUnless { stopped }?.let { (it * 1000).toLong() }
            PROP_VOLUME -> if (double != null) mutableVolume.value = (double / 100).toFloat()
            PROP_SPEED -> if (double != null) mutableSpeed.value = double.toFloat()
            PROP_PAUSE, PROP_IDLE, PROP_PAUSED_FOR_CACHE ->
                synchronized(lock) {
                    when (name) {
                        PROP_PAUSE -> paused = flag == true
                        PROP_IDLE -> idle = flag == true
                        else -> waitingForData = flag == true
                    }
                    updateStatus()
                }
        }
    }

    private fun onEndFile(endFile: Pointer) {
        val reason = endFile.getInt(END_FILE_REASON_OFFSET)
        synchronized(lock) {
            // A "stopped" end belongs to the song being replaced; the new one is still loading.
            if (reason == END_REASON_EOF || reason == END_REASON_ERROR) loading = false
            ended = reason == END_REASON_EOF
            updateStatus()
        }
        when (reason) {
            END_REASON_EOF -> {
                mutableDuration.value?.let { mutablePosition.value = it }
                mutableEvents.tryEmit(PlayerEvent.Ended)
            }
            END_REASON_ERROR -> {
                val reasonText = mpv.mpv_error_string(endFile.getInt(END_FILE_ERROR_OFFSET))
                val message = listOfNotNull(reasonText, lastProblem).joinToString(": ")
                Log.w(TAG, "Track failed: $message")
                mutableDuration.value = null
                mutablePosition.value = 0
                mutableEvents.tryEmit(PlayerEvent.Error(message))
            }
        }
    }

    private fun onLog(message: Pointer) {
        val prefix = message.getPointer(LOG_PREFIX_OFFSET)?.getString(0, "UTF-8").orEmpty()
        val level = message.getPointer(LOG_LEVEL_OFFSET)?.getString(0, "UTF-8").orEmpty()
        val text = redact(message.getPointer(LOG_TEXT_OFFSET)?.getString(0, "UTF-8").orEmpty().trim())
        if (text.isEmpty()) return
        if (level == "error" || level == "fatal") lastProblem = text
        Log.w(TAG, "mpv $level [$prefix] $text")
    }

    /** Must be called holding [lock]. */
    private fun updateStatus() {
        mutableStatus.value =
            when {
                loading -> PlaybackStatus.LOADING
                stopped -> PlaybackStatus.IDLE
                ended -> PlaybackStatus.ENDED
                idle -> PlaybackStatus.IDLE
                paused -> PlaybackStatus.PAUSED
                waitingForData -> PlaybackStatus.BUFFERING
                else -> PlaybackStatus.PLAYING
            }
    }

    companion object {
        private const val TAG = "player"
        private const val PROP_TIME_POS = "time-pos"
        private const val PROP_DURATION = "duration"
        private const val PROP_PAUSE = "pause"
        private const val PROP_IDLE = "idle-active"
        private const val PROP_PAUSED_FOR_CACHE = "paused-for-cache"
        private const val PROP_VOLUME = "volume"
        private const val PROP_SPEED = "speed"

        /** Stream addresses carry signatures and the user's IP in the query: keep them out of logs. */
        private val queryString = Regex("""\?\S*""")

        internal fun redact(text: String): String = text.replace(queryString, "?…")

        private fun seconds(ms: Long) = String.format(Locale.ROOT, "%.3f", ms / 1000.0)

        /**
         * Loads libmpv and starts an engine. Throws when `libmpv-2.dll` is missing or broken.
         * Takes a moment (the library is large), so call it off the UI thread.
         */
        fun create(audioOutput: String = "wasapi"): MpvPlayerEngine {
            val mpv = MpvLibrary.load()
            val ctx = mpv.mpv_create() ?: error("libmpv could not create a player")
            val options =
                listOf(
                    "vid" to "no",
                    "video" to "no",
                    "audio-display" to "no",
                    "ao" to audioOutput,
                    "audio-client-name" to "Yuma Desktop",
                    "idle" to "yes",
                    "terminal" to "no",
                    "config" to "no",
                    "load-scripts" to "no",
                    "ytdl" to "no",
                    "osc" to "no",
                    "input-default-bindings" to "no",
                    "volume-max" to "100",
                    "network-timeout" to "15",
                    // Keep memory low (plan §7): mpv's default read-ahead for streams is 150 MB.
                    "demuxer-max-bytes" to "24MiB",
                    "demuxer-max-back-bytes" to "8MiB",
                )
            for ((name, value) in options) {
                val result = mpv.mpv_set_option_string(ctx, name, value)
                if (result < 0) Log.w(TAG, "Option $name=$value refused: ${mpv.mpv_error_string(result)}")
            }
            val started = mpv.mpv_initialize(ctx)
            if (started < 0) {
                mpv.mpv_terminate_destroy(ctx)
                error("libmpv did not start: ${mpv.mpv_error_string(started)}")
            }
            readVersion(mpv, ctx)?.let { Log.i(TAG, "Player ready ($it, audio output $audioOutput)") }
            return MpvPlayerEngine(mpv, ctx)
        }

        private fun readVersion(
            mpv: MpvLibrary,
            ctx: Pointer,
        ): String? =
            mpv.mpv_get_property_string(ctx, "mpv-version")?.let { pointer ->
                try {
                    pointer.getString(0, "UTF-8")
                } finally {
                    mpv.mpv_free(pointer)
                }
            }
    }
}

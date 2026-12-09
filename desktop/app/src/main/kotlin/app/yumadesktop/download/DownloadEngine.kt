/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.download

import app.yumadesktop.data.db.entities.FormatEntity
import app.yumadesktop.platform.Log
import app.yumadesktop.player.Track
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.stream.ResolvedStream
import app.yumadesktop.stream.StreamResolveException
import app.yumadesktop.stream.StreamResolver
import app.yumadesktop.stream.downloadQuality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.coroutines.coroutineContext

/** Where one song in the download queue stands. Finished songs leave the queue. */
enum class DownloadStatus { QUEUED, RUNNING, PAUSED, FAILED }

/** Why one song could not be downloaded. The others carry on. */
enum class DownloadProblem {
    /** Removed, private or blocked in this country. */
    UNAVAILABLE,

    /** Age-restricted or members-only. */
    SIGN_IN_REQUIRED,

    /** YouTube gave no stream that works. */
    NO_STREAM,

    /** YouTube's media server kept refusing or failing. */
    SERVER,

    /** The saved file did not come out right. */
    DAMAGED,
}

/**
 * Why the whole queue stopped. It stays stopped until [DownloadEngine.resumeAll]: a refusal is
 * never worked around (hard rule 3), it is reported.
 */
enum class QueueStop { BOT_CHECK, SIGN_IN_REQUIRED, RATE_LIMITED, NETWORK, DISK_FULL, BY_USER }

data class DownloadItem(
    val track: Track,
    val status: DownloadStatus,
    val bytes: Long = 0,
    /** The song's size, once known. */
    val total: Long? = null,
    val problem: DownloadProblem? = null,
)

data class DownloadQueueState(
    /** Songs still to be downloaded, in order. */
    val items: List<DownloadItem> = emptyList(),
    val stopped: QueueStop? = null,
)

/** Finds a song's stream for downloading. */
interface DownloadStreams {
    /** Throws [StreamResolveException]. */
    suspend fun resolve(videoId: String): ResolvedStream

    /** The address given for [videoId] stopped working: the next [resolve] fetches a new one. */
    fun invalidate(videoId: String)
}

/** The app's stream resolver, at the quality chosen for playing (a separate setting comes in 9.8). */
class ResolverDownloadStreams(
    private val resolver: StreamResolver,
    private val settings: SettingsStore,
) : DownloadStreams {
    override suspend fun resolve(videoId: String) = resolver.resolve(videoId, downloadQuality(settings.data.first()))

    override fun invalidate(videoId: String) = resolver.invalidate(videoId)
}

/**
 * Downloads the queued songs (task 9.3), at most [maxParallel] at a time, in parts of
 * [partBytes] (one long request is slowed to playing speed by YouTube, DECISIONS.md 9.1).
 * A part file is continued where it stopped, also after a restart. Every action returns at once.
 *
 * [calls] must be the app's network ([app.yumadesktop.network.AppNetwork.calls]), so the proxy
 * and DNS settings apply.
 */
class DownloadEngine(
    private val store: DownloadStore,
    private val streams: DownloadStreams,
    private val calls: Call.Factory,
    /** Free space where the downloads go. */
    private val freeBytes: (File) -> Long = { it.usableSpace },
    private val maxParallel: Int = 2,
    private val partBytes: Long = PART_BYTES,
    private val retryDelayMs: Long = 2_000,
    /** Wait before asking again when no stream was found; grows with each try. */
    private val lookupRetryDelayMs: Long = 750,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** Told about each song that is now on this computer. Must return at once. */
    private val onDownloaded: (Track) -> Unit = {},
) : AutoCloseable {
    private class Entry(
        val track: Track,
        var status: DownloadStatus,
        var bytes: Long = 0,
        var total: Long? = null,
        var problem: DownloadProblem? = null,
        var job: Job? = null,
    )

    private sealed interface Outcome {
        data object Done : Outcome

        data class Failed(
            val problem: DownloadProblem,
        ) : Outcome

        data class StopQueue(
            val reason: QueueStop,
        ) : Outcome
    }

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()
    private var stopped: QueueStop? = null
    private var started = false

    /** Songs refused for needing sign-in, one after another: many in a row means the account, not the song. */
    private var signInRefusalsInRow = 0

    private val mutableState = MutableStateFlow(DownloadQueueState())
    val state: StateFlow<DownloadQueueState> = mutableState.asStateFlow()

    /** Picks up the queue saved by the last run and starts downloading. Call once, after [DownloadStore.tidyUp]. */
    fun start(): Job =
        scope.launch {
            val saved = store.queued()
            synchronized(lock) {
                for (track in saved) entries.getOrPut(track.id) { Entry(track, DownloadStatus.QUEUED) }
                started = true
                if (saved.isNotEmpty()) Log.i(TAG, "${saved.size} songs waiting to be downloaded")
                pump()
            }
        }

    /** Adds songs to the queue; ones already downloaded or waiting are left out. */
    fun download(tracks: List<Track>): Job =
        scope.launch {
            store.enqueue(tracks)
            val queued = store.queued().map { it.id }.toSet()
            synchronized(lock) {
                for (track in tracks) {
                    if (track.id in queued) entries.getOrPut(track.id) { Entry(track, DownloadStatus.QUEUED) }
                }
                pump()
            }
        }

    /** Holds these songs until [resume]. A half file is kept. (Not remembered after a restart.) */
    fun pause(videoIds: Collection<String>) =
        synchronized(lock) {
            for (id in videoIds) {
                val entry = entries[id] ?: continue
                if (entry.status == DownloadStatus.QUEUED || entry.status == DownloadStatus.RUNNING) {
                    entry.status = DownloadStatus.PAUSED
                    entry.job?.cancel()
                    entry.job = null
                }
            }
            pump()
        }

    /** Puts paused or failed songs back in the queue. */
    fun resume(videoIds: Collection<String>) =
        synchronized(lock) {
            for (id in videoIds) {
                val entry = entries[id] ?: continue
                if (entry.status == DownloadStatus.PAUSED || entry.status == DownloadStatus.FAILED) {
                    entry.status = DownloadStatus.QUEUED
                    entry.problem = null
                }
            }
            pump()
        }

    /** Same as [resume], for failed songs. */
    fun retry(videoIds: Collection<String>) = resume(videoIds)

    /** Takes songs out of the queue and deletes what was fetched of them (or their finished download). */
    fun cancel(videoIds: Collection<String>): Job {
        val jobs =
            synchronized(lock) {
                val running = videoIds.mapNotNull { entries.remove(it)?.job?.also(Job::cancel) }
                pump()
                running
            }
        return scope.launch {
            jobs.joinAll() // the part file is closed before it is deleted
            store.remove(videoIds)
        }
    }

    /** Empties the queue and removes every download (task 9.8). */
    fun cancelAll(): Job {
        val jobs =
            synchronized(lock) {
                val running = entries.values.mapNotNull { it.job?.also(Job::cancel) }
                entries.clear()
                stopped = null
                publish()
                running
            }
        return scope.launch {
            jobs.joinAll()
            store.removeAll()
        }
    }

    /** Stops the whole queue; running songs keep their half file and go back to waiting. */
    fun pauseAll() = synchronized(lock) { stopQueue(QueueStop.BY_USER) }

    /** Starts the queue again after [pauseAll] or after it stopped by itself. */
    fun resumeAll() =
        synchronized(lock) {
            if (stopped != null) Log.i(TAG, "Downloads resumed")
            stopped = null
            signInRefusalsInRow = 0
            pump()
        }

    override fun close() = scope.cancel()

    /** Must hold [lock]. */
    private fun stopQueue(reason: QueueStop) {
        if (stopped == null) Log.w(TAG, "Downloads stopped: $reason")
        stopped = reason
        for (entry in entries.values) {
            if (entry.status == DownloadStatus.RUNNING) {
                entry.job?.cancel()
                entry.job = null
                entry.status = DownloadStatus.QUEUED
            }
        }
        publish()
    }

    /** Starts waiting songs while there is room. Must hold [lock]. */
    private fun pump() {
        if (started && stopped == null) {
            var running = entries.values.count { it.status == DownloadStatus.RUNNING }
            for (entry in entries.values) {
                if (running >= maxParallel) break
                if (entry.status != DownloadStatus.QUEUED) continue
                entry.status = DownloadStatus.RUNNING
                entry.problem = null
                running++
                launchDownload(entry)
            }
        }
        publish()
    }

    private fun launchDownload(entry: Entry) {
        lateinit var job: Job
        job =
            scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                val outcome =
                    try {
                        fetch(entry.track) { bytes, total ->
                            synchronized(lock) {
                                if (entry.job === job) {
                                    entry.bytes = bytes
                                    entry.total = total
                                    publish()
                                }
                            }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.w(TAG, "${entry.track.id}: unexpected ${error.javaClass.simpleName}: ${error.message}")
                        Outcome.Failed(DownloadProblem.DAMAGED)
                    }
                coroutineContext.ensureActive()
                if (outcome == Outcome.Done) onDownloaded(entry.track)
                synchronized(lock) {
                    if (entry.job !== job) return@synchronized // paused or cancelled meanwhile
                    entry.job = null
                    when (outcome) {
                        Outcome.Done -> {
                            entries.remove(entry.track.id)
                            signInRefusalsInRow = 0
                        }
                        is Outcome.Failed -> {
                            entry.status = DownloadStatus.FAILED
                            entry.problem = outcome.problem
                            if (outcome.problem == DownloadProblem.SIGN_IN_REQUIRED) {
                                if (++signInRefusalsInRow >= SIGN_IN_REFUSALS_TO_STOP) stopQueue(QueueStop.SIGN_IN_REQUIRED)
                            } else {
                                signInRefusalsInRow = 0
                            }
                        }
                        is Outcome.StopQueue -> {
                            entry.status = DownloadStatus.QUEUED
                            stopQueue(outcome.reason)
                        }
                    }
                    pump()
                }
            }
        entry.job = job
        job.start()
    }

    private suspend fun fetch(
        track: Track,
        progress: (Long, Long?) -> Unit,
    ): Outcome {
        val id = track.id
        // Finished just before it was paused last time: nothing left to do.
        if (store.isDownloaded(id)) return Outcome.Done
        var stream = resolve(id).let { it.first ?: return it.second!! }
        val part = store.partFile(id)
        var total = clen(stream.url)
        var position = if (part.isFile) part.length() else 0L
        if (total != null && position > total) {
            part.delete()
            position = 0
        }
        if (position > 0) Log.i(TAG, "$id: continuing from ${position / 1024} KB")
        total?.let { if (freeBytes(store.folder) < it - position + RESERVE_BYTES) return Outcome.StopQueue(QueueStop.DISK_FULL) }
        progress(position, total)

        var renewals = 0
        var serverErrors = 0
        var restarted = false
        while (total == null || position < total) {
            coroutineContext.ensureActive()
            val end = (position + partBytes - 1).let { if (total != null) minOf(it, total - 1) else it }
            val request =
                Request
                    .Builder()
                    .url(stream.url)
                    .apply { stream.headers.forEach { (name, value) -> header(name, value) } }
                    .header("Accept-Encoding", "identity")
                    .header("Range", "bytes=$position-$end")
                    .build()
            val result =
                try {
                    runInterruptible { fetchPart(request, part) }
                } catch (error: IOException) {
                    Log.i(TAG, "$id: connection lost at ${position / 1024} KB (${error.javaClass.simpleName})")
                    return Outcome.StopQueue(QueueStop.NETWORK)
                }
            when (result) {
                is PartResult.Saved -> {
                    if (total == null) {
                        total = result.total ?: return Outcome.Failed(DownloadProblem.SERVER)
                        if (freeBytes(store.folder) < total - position + RESERVE_BYTES) {
                            return Outcome.StopQueue(QueueStop.DISK_FULL)
                        }
                    }
                    if (result.bytes == 0L) return Outcome.Failed(DownloadProblem.SERVER)
                    position += result.bytes
                    serverErrors = 0
                    progress(position, total)
                }
                PartResult.DiskFull -> return Outcome.StopQueue(QueueStop.DISK_FULL)
                is PartResult.Refused ->
                    when (val code = result.code) {
                        // The address expired or was refused: ask for a new one and go on from the same byte.
                        403, 410 -> {
                            if (++renewals > MAX_RENEWALS) {
                                Log.w(TAG, "$id: still refused ($code) after $MAX_RENEWALS new addresses")
                                return Outcome.Failed(DownloadProblem.SERVER)
                            }
                            Log.i(TAG, "$id: address refused ($code), asking for a new one")
                            streams.invalidate(id)
                            stream = resolve(id).let { it.first ?: return it.second!! }
                        }
                        // Asked to slow down: stop everything, never go around it.
                        429 -> return Outcome.StopQueue(QueueStop.RATE_LIMITED)
                        416 -> {
                            if (restarted) return Outcome.Failed(DownloadProblem.DAMAGED)
                            Log.i(TAG, "$id: the half file does not fit the song, starting again")
                            restarted = true
                            part.delete()
                            position = 0
                            total = clen(stream.url)
                        }
                        in 500..599 -> {
                            if (++serverErrors > MAX_SERVER_ERRORS) return Outcome.Failed(DownloadProblem.SERVER)
                            delay(retryDelayMs * serverErrors)
                        }
                        else -> {
                            Log.w(TAG, "$id: unexpected answer $code")
                            return Outcome.Failed(DownloadProblem.SERVER)
                        }
                    }
            }
        }

        val format =
            FormatEntity(
                id = downloadFormatId(id),
                itag = stream.itag,
                mimeType = stream.mimeType.substringBefore(';').trim(),
                codecs = stream.mimeType.substringAfter("codecs=", "").trim().removeSurrounding("\""),
                bitrate = stream.bitrate,
                sampleRate = null,
                contentLength = total,
                loudnessDb = stream.loudnessDb,
                playbackUrl = null,
            )
        if (!store.complete(track, format)) {
            Log.w(TAG, "$id: the finished file had the wrong size, deleted")
            part.delete()
            return Outcome.Failed(DownloadProblem.DAMAGED)
        }
        Log.i(TAG, "$id: downloaded (${total / 1024} KB, itag ${stream.itag})")
        return Outcome.Done
    }

    /**
     * The stream, or why there is none. "No stream" may be a passing hiccup (idea from the Android
     * app, #219), so it is asked up to [LOOKUP_ATTEMPTS] times, a little longer apart each time;
     * every other answer (gone, sign-in, bot check, no network) is final at once.
     */
    private suspend fun resolve(videoId: String): Pair<ResolvedStream?, Outcome?> {
        var attempt = 1
        while (true) {
            try {
                return streams.resolve(videoId) to null
            } catch (error: StreamResolveException) {
                if (error.reason == StreamResolveException.Reason.NO_STREAM && attempt < LOOKUP_ATTEMPTS) {
                    Log.i(TAG, "$videoId: no stream, asking again (try ${attempt + 1} of $LOOKUP_ATTEMPTS)")
                    streams.invalidate(videoId)
                    delay(lookupRetryDelayMs * attempt)
                    attempt++
                    continue
                }
                return null to outcomeOf(videoId, error)
            }
        }
    }

    private fun outcomeOf(
        videoId: String,
        error: StreamResolveException,
    ): Outcome {
        Log.i(TAG, "$videoId: no stream (${error.reason})")
        return when (error.reason) {
            StreamResolveException.Reason.BOT_CHECK -> Outcome.StopQueue(QueueStop.BOT_CHECK)
            StreamResolveException.Reason.NETWORK -> Outcome.StopQueue(QueueStop.NETWORK)
            StreamResolveException.Reason.SIGN_IN_REQUIRED -> Outcome.Failed(DownloadProblem.SIGN_IN_REQUIRED)
            StreamResolveException.Reason.UNAVAILABLE -> Outcome.Failed(DownloadProblem.UNAVAILABLE)
            StreamResolveException.Reason.NO_STREAM -> Outcome.Failed(DownloadProblem.NO_STREAM)
        }
    }

    private sealed interface PartResult {
        data class Saved(
            val bytes: Long,
            val total: Long?,
        ) : PartResult

        data class Refused(
            val code: Int,
        ) : PartResult

        data object DiskFull : PartResult
    }

    /** One ranged request, appended to [part]. Network trouble throws; disk trouble is [PartResult.DiskFull]. */
    private fun fetchPart(
        request: Request,
        part: File,
    ): PartResult =
        calls.newCall(request).execute().use { response ->
            if (response.code != 206) return PartResult.Refused(response.code)
            val total =
                response.header("Content-Range")?.substringAfter('/', "")?.toLongOrNull()
            val input = response.body?.byteStream() ?: return PartResult.Saved(0, total)
            var saved = 0L
            val out =
                try {
                    FileOutputStream(part, true)
                } catch (_: IOException) {
                    return PartResult.DiskFull
                }
            out.use {
                val buffer = ByteArray(BUFFER)
                while (true) {
                    val read = input.read(buffer) // network trouble throws from here
                    if (read < 0) break
                    try {
                        out.write(buffer, 0, read)
                    } catch (error: IOException) {
                        Log.w(TAG, "Could not write ${part.name}: ${error.message}")
                        return PartResult.DiskFull
                    }
                    saved += read
                }
            }
            PartResult.Saved(saved, total)
        }

    private fun clen(url: String): Long? = url.toHttpUrlOrNull()?.queryParameter("clen")?.toLongOrNull()?.takeIf { it > 0 }

    /** Must hold [lock]. */
    private fun publish() {
        mutableState.value =
            DownloadQueueState(
                items = entries.values.map { DownloadItem(it.track, it.status, it.bytes, it.total, it.problem) },
                stopped = stopped,
            )
    }

    companion object {
        const val PART_BYTES = 1024L * 1024L
        const val LOOKUP_ATTEMPTS = 3
        private const val TAG = "download"
        private const val BUFFER = 64 * 1024

        /** Room left on the disk after a song, so a download never fills it up. */
        const val RESERVE_BYTES = 200L * 1024 * 1024
        private const val MAX_RENEWALS = 2
        private const val MAX_SERVER_ERRORS = 2
        private const val SIGN_IN_REFUSALS_TO_STOP = 3
    }
}

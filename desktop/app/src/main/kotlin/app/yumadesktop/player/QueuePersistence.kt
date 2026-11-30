/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import app.yumadesktop.platform.Log
import app.yumadesktop.settings.PersistentQueueKey
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private const val TAG = "queue"

/**
 * Keeps the queue and the place in the song in [file], and brings them back (paused) at the next
 * start. Saved shortly after the queue changes or playback pauses, every few seconds while a
 * song plays, and when the app closes. "Persistent queue" in Settings turns it off.
 */
class QueuePersistence(
    private val player: PlayerController,
    private val file: File,
    private val settings: SettingsStore,
    /** Takes out what must not come back (blocked artists, hidden songs). */
    private val filter: suspend (SavedQueue) -> SavedQueue = { it },
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val soonMs: Long = 1_000,
    private val whilePlayingMs: Long = 5_000,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()

    /** What the file holds. Guarded by [mutex]. */
    private var written: SavedQueue? = null

    /** Done once the old queue was read: nothing is saved before, or it would be overwritten. */
    private val read = CompletableDeferred<Unit>()

    private val watching =
        scope.launch {
            restore()
            read.complete(Unit)
            val enabled = settings.observe(PersistentQueueKey, true)
            launch {
                combine(player.queue.state, player.state.map { it.status }.distinctUntilChanged(), enabled) { a, b, c -> Triple(a, b, c) }
                    .collectLatest {
                        delay(soonMs) // a drag changes the queue many times
                        save()
                    }
            }
            while (true) {
                delay(whilePlayingMs)
                save()
            }
        }

    private suspend fun restore() {
        try {
            if (settings.get(PersistentQueueKey) == false || !file.isFile) return
            val saved = Json { ignoreUnknownKeys = true }.decodeFromString<SavedQueue>(file.readText())
            val allowed = filter(saved)
            if (player.restore(allowed)) {
                mutex.withLock { written = allowed }
                Log.i(TAG, "Restored ${allowed.tracks.size} songs, at ${allowed.currentIndex + 1}, ${allowed.positionMs / 1000} s")
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // A damaged file must not stop the app; the next save replaces it.
            Log.w(TAG, "Could not read the saved queue", error)
        }
    }

    /** Writes the queue now, if it differs from the file. */
    suspend fun save() =
        mutex.withLock {
            if (settings.get(PersistentQueueKey) == false) {
                if (file.isFile && file.delete()) Log.i(TAG, "Persistent queue is off: removed the saved queue")
                written = null
                return@withLock
            }
            val now = player.savedQueue()
            if (now == written) return@withLock
            try {
                write(Json.encodeToString(SavedQueue.serializer(), now))
                written = now
            } catch (error: IOException) {
                Log.w(TAG, "Could not save the queue", error) // tried again at the next change
            }
        }

    /** Replaces the file in one step, so a crash cannot leave half a queue. */
    private suspend fun write(text: String) {
        file.parentFile?.mkdirs()
        val next = File(file.path + ".new")
        next.writeText(text)
        // Windows can refuse for a moment, for example while a virus scanner reads the file.
        for (wait in RETRY_AFTER_MS) {
            try {
                move(next)
                return
            } catch (error: IOException) {
                Log.w(TAG, "Could not replace the saved queue, trying again: ${error.javaClass.simpleName}")
                delay(wait)
            }
        }
        move(next)
    }

    private fun move(next: File) {
        Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** The app is closing: saves the place in the song. Call before the player closes. */
    override fun close() {
        runBlocking {
            withTimeoutOrNull(CLOSE_WAIT_MS) {
                read.await() // closed right after the start: let the old queue be read first
                watching.cancel()
                save()
            }
        }
        scope.cancel()
    }

    private companion object {
        const val CLOSE_WAIT_MS = 3_000L
        val RETRY_AFTER_MS = listOf(50L, 200L, 600L)
    }
}

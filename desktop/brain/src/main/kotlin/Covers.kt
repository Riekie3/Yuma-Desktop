/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The pictures the window shows (step R1.8): it asks for an address and gets a file to read.
package app.yumadesktop.brain

import app.yumadesktop.download.SavedCovers
import app.yumadesktop.platform.Log
import app.yumadesktop.ui.images.resizeThumbnail
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** The sizes the storage page offers, as `ImageCacheSizesMb` of the app; anything else is 256 MB. */
internal fun pictureLimit(savedMb: Int?): Long = (savedMb?.takeIf { it in listOf(128, 256, 512, 1024) } ?: 256) * 1024L * 1024

/**
 * Where a picture is on disk: the saved cover of a downloaded song, else the cache in [folder]
 * (kept under [limit] bytes, the longest unused thrown out first), else the internet. At most
 * [PARALLEL] are fetched at a time, the newest request first, and each address only once.
 */
class Covers(
    private val folder: File,
    private val saved: SavedCovers,
    private val calls: Call.Factory,
    private val limit: suspend () -> Long,
) : AutoCloseable {
    private class Fetch(val file: Deferred<File?>) {
        var waiting = 0
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fetches = HashMap<String, Fetch>()

    // The places for downloads; guarded by [turns].
    private val turns = ArrayDeque<CompletableDeferred<Unit>>()
    private var running = 0

    // Bytes in the cache, -1 until counted; guarded by [disk].
    private val disk = Any()
    private var bytes = -1L

    /** The file with the picture at [url], at least [px] wide where the server has it, or null. */
    suspend fun cover(
        url: String,
        px: Int,
    ): File? {
        withContext(Dispatchers.IO) { saved.fileFor(url)?.takeIf { it.isFile } }?.let { return it }
        val address = address(url, px)
        val file = File(folder, nameOf(address))
        val cached =
            withContext(Dispatchers.IO) {
                // Its time of last use decides what is thrown out first.
                file.takeIf { it.isFile }?.also { it.setLastModified(System.currentTimeMillis()) }
            }
        if (cached != null) return cached
        val fetch =
            synchronized(fetches) {
                fetches
                    .getOrPut(address) { Fetch(scope.async(start = CoroutineStart.LAZY) { fetch(address, file) }) }
                    .also { it.waiting++ }
            }
        try {
            return fetch.file.await()
        } finally {
            synchronized(fetches) {
                if (--fetch.waiting == 0) {
                    fetches.remove(address, fetch)
                    fetch.file.cancel() // nobody waits any more; does nothing when it is done
                }
            }
        }
    }

    /** The bytes the cache uses now. */
    fun used(): Long = synchronized(disk) { counted() }

    suspend fun allowed(): Long = limit()

    fun clear() {
        synchronized(disk) {
            folder.listFiles().orEmpty().forEach { it.delete() }
            bytes = -1
        }
    }

    override fun close() = scope.cancel()

    private suspend fun fetch(
        address: String,
        file: File,
    ): File? {
        takeTurn()
        try {
            if (!download(address, file)) return null
            trim(limit(), keep = file)
            return file
        } finally {
            endTurn()
        }
    }

    private suspend fun takeTurn() {
        val turn =
            synchronized(turns) {
                if (running < PARALLEL) {
                    running++
                    return
                }
                CompletableDeferred<Unit>().also { turns.addLast(it) }
            }
        try {
            turn.await()
        } catch (error: Throwable) {
            // Not in the line any more means the place was just given to this one.
            if (!synchronized(turns) { turns.remove(turn) }) endTurn()
            throw error
        }
    }

    private fun endTurn() {
        synchronized(turns) {
            val next = turns.removeLastOrNull() // the newest first
            if (next == null) running-- else next.complete(Unit)
        }
    }

    private suspend fun download(
        address: String,
        file: File,
    ): Boolean =
        coroutineScope {
            var part: File? = null
            try {
                val call = calls.newCall(Request.Builder().url(address).build())
                // Stops the transfer when the last one waiting has gone.
                val stop =
                    launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                        try {
                            awaitCancellation()
                        } finally {
                            call.cancel()
                        }
                    }
                try {
                    call.execute().use { response ->
                        val body = response.body
                        // A network that blocks a site answers with a page instead of a picture.
                        if (!response.isSuccessful || body == null || body.contentType()?.type == "text") return@coroutineScope false
                        folder.mkdirs()
                        val temporary = File.createTempFile("cover", ".tmp", folder).also { part = it }
                        temporary.outputStream().use { out -> body.byteStream().copyTo(out) }
                        synchronized(disk) {
                            counted()
                            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                            bytes += file.length()
                        }
                        true
                    }
                } finally {
                    stop.cancel()
                }
            } catch (error: IOException) {
                ensureActive()
                Log.w(TAG, "A picture could not be fetched: ${error.javaClass.simpleName}")
                false
            } catch (error: IllegalArgumentException) {
                false // not a web address
            } finally {
                part?.delete() // already gone when it was moved into place
            }
        }

    private fun counted(): Long {
        if (bytes < 0) {
            val files = folder.listFiles().orEmpty()
            files.filter { it.name.endsWith(".tmp") && System.currentTimeMillis() - it.lastModified() > STALE_MS }.forEach { it.delete() }
            bytes = files.filterNot { it.name.endsWith(".tmp") }.sumOf { it.length() }
        }
        return bytes
    }

    /** Throws out the longest unused pictures until [max] holds. */
    private fun trim(
        max: Long,
        keep: File,
    ) {
        synchronized(disk) {
            if (counted() <= max) return
            val files =
                folder
                    .listFiles()
                    .orEmpty()
                    .filter { !it.name.endsWith(".tmp") && it.name != keep.name }
                    .map { it to it.lastModified() }
                    .sortedBy { it.second }
            for ((file, _) in files) {
                if (bytes <= max / 10 * 9) break // a little room, so that not every new picture trims
                val size = file.length()
                if (file.delete()) bytes -= size
            }
        }
    }

    companion object {
        private const val TAG = "covers"
        private const val PARALLEL = 6
        private const val STALE_MS = 60_000L
        private val SIZES = listOf(60, 120, 226, 544)

        /** The address that is fetched: the next size up from [px] that the screens use. */
        fun address(
            url: String,
            px: Int,
        ): String = resizeThumbnail(url, SIZES.firstOrNull { it >= px } ?: SIZES.last())

        private fun nameOf(address: String): String =
            MessageDigest.getInstance("SHA-1").digest(address.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

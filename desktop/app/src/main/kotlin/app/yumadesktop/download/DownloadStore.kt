/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.download

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.data.db.entities.FormatEntity
import app.yumadesktop.library.toMediaMetadata
import app.yumadesktop.platform.Log
import app.yumadesktop.player.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime

/** The format row's id for a song from YouTube Music, as Android writes it. */
fun downloadFormatId(videoId: String): String = "${videoId}_YT_MUSIC"

/** A downloaded song that can be played; [format] holds what was recorded about it. */
class OfflineCopy(
    val file: File,
    val format: FormatEntity?,
)

/**
 * The downloaded songs on this computer (task 9.2). In [folder], named by video id:
 *  - `<id>.part`   a song being fetched,
 *  - `<id>.webm` / `<id>.m4a`   a complete song, exactly as YouTube sent it,
 *  - `queue.json`  the songs still to be fetched.
 *
 * A song counts as downloaded only when its complete file is there AND `dateDownload` is set in
 * the database; both are done last, so a crash can never leave half a song looking complete.
 */
class DownloadStore(
    val folder: File,
    private val database: MusicDatabase,
    private val clock: () -> LocalDateTime = LocalDateTime::now,
) {
    private val lock = Mutex()
    private val queueFile = File(folder, QUEUE_FILE)

    /** Ids of the downloaded songs, for marks and the "Downloaded" list. */
    val downloadedIds: Flow<Set<String>> get() = database.downloadedSongIds().map { it.toSet() }

    /** The complete file of a song, or null when it is not (or no longer) there. */
    fun fileOf(videoId: String): File? {
        if (!isSafeId(videoId)) return null
        return FINISHED.map { File(folder, "$videoId.$it") }.firstOrNull { it.isFile && it.length() > 0 }
    }

    /** True when the song's file is here and recorded. */
    suspend fun isDownloaded(videoId: String): Boolean =
        fileOf(videoId) != null && database.getSongById(videoId)?.song?.dateDownload != null

    /**
     * The downloaded file to play, or null when the song is not downloaded. A file that is gone,
     * has the wrong length or no longer starts like an audio file is forgotten (task 9.4).
     */
    suspend fun offlineCopy(videoId: String): OfflineCopy? =
        locked {
            if (!isSafeId(videoId)) return@locked null
            if (database.getSongById(videoId)?.song?.dateDownload == null) return@locked null
            val format = database.getFormatById(downloadFormatId(videoId))
            val file = fileOf(videoId)
            if (file != null) {
                val sound =
                    try {
                        looksSound(file, format?.contentLength ?: 0)
                    } catch (error: IOException) {
                        // Held by another program for a moment: not proof of damage.
                        Log.w(TAG, "$videoId: the download could not be read: ${error.javaClass.simpleName}")
                        return@locked null
                    }
                if (sound) return@locked OfflineCopy(file, format)
            }
            Log.w(TAG, "$videoId: the download is ${if (file == null) "gone" else "damaged"}, forgetting it")
            database.withTransaction { setDateDownload(videoId, null) }
            FINISHED.forEach { delete(File(folder, "$videoId.$it")) }
            null
        }

    /** Where a song is written while it is fetched. Creates the folder. */
    fun partFile(videoId: String): File {
        require(isSafeId(videoId)) { "Not a video id" }
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Could not create the downloads folder")
        return File(folder, "$videoId.$PART")
    }

    /** What the downloads take on the disk, covers and unfinished songs included. */
    suspend fun usedBytes(): Long =
        withContext(Dispatchers.IO) { folder.walkBottomUp().filter { it.isFile }.sumOf { it.length() } }

    /** The room left on the drive the downloads are on. */
    suspend fun freeBytes(): Long =
        withContext(Dispatchers.IO) { generateSequence(folder.absoluteFile) { it.parentFile }.first { it.exists() }.usableSpace }

    /** The songs still to be fetched, oldest first. */
    suspend fun queued(): List<Track> = locked { readQueue() }

    /** Adds songs to be fetched; ones already waiting or already here are left out. */
    suspend fun enqueue(tracks: List<Track>) =
        locked {
            val waiting = readQueue()
            val known = waiting.mapTo(mutableSetOf()) { it.id }
            val added = tracks.filter { isSafeId(it.id) && !alreadyHere(it.id) && known.add(it.id) }
            if (added.isNotEmpty()) writeQueue(waiting + added)
        }

    /**
     * True when there is nothing to fetch. A removed song whose file could not be deleted yet
     * (the player holds it) is simply marked as downloaded again.
     */
    private suspend fun alreadyHere(videoId: String): Boolean {
        val file = fileOf(videoId) ?: return false
        val song = database.getSongById(videoId)?.song ?: return false
        if (song.dateDownload != null) return true
        val format = database.getFormatById(downloadFormatId(videoId)) ?: return false
        if (!runCatching { looksSound(file, format.contentLength) }.getOrDefault(false)) return false
        database.withTransaction { setDateDownload(videoId, clock()) }
        return true
    }

    /**
     * The part file of [track] is complete: makes it the song's file and records it.
     * Returns false, changing nothing, when there is no part file or it has the wrong length.
     */
    suspend fun complete(
        track: Track,
        format: FormatEntity,
    ): Boolean =
        locked {
            val part = partFile(track.id)
            val length = part.length()
            if (!part.isFile || length == 0L || (format.contentLength > 0 && length != format.contentLength)) {
                return@locked false
            }
            val finished = File(folder, "${track.id}.${extensionFor(format.mimeType)}")
            // A copy in another format from an earlier download would be left behind.
            FINISHED.map { File(folder, "${track.id}.$it") }.filter { it != finished }.forEach(::delete)
            move(part, finished)
            database.withTransaction {
                if (getSongById(track.id) == null) insert(track.toMediaMetadata())
                setDateDownload(track.id, clock())
                upsert(format.copy(id = downloadFormatId(track.id), contentLength = length))
            }
            writeQueue(readQueue().filterNot { it.id == track.id })
            true
        }

    /** Removes the download (or the waiting entry) of each song. The song stays in the library. */
    suspend fun remove(videoIds: Collection<String>) =
        locked {
            val ids = videoIds.filter(::isSafeId).toSet()
            if (ids.isEmpty()) return@locked
            writeQueue(readQueue().filterNot { it.id in ids })
            database.withTransaction { for (id in ids) setDateDownload(id, null) }
            // A file the player still holds open stays for now; tidyUp deletes it at the next start.
            for (id in ids) (FINISHED + PART).forEach { delete(File(folder, "$id.$it")) }
        }

    /**
     * Removes every download and waiting song, with any leftover file of this class. The songs
     * stay in the library. A file the player holds open goes at the next start.
     */
    suspend fun removeAll() {
        remove(database.downloadedSongIds().first() + queued().map { it.id })
        locked {
            for (file in folder.listFiles().orEmpty()) {
                val ours = file.extension == PART || file.extension in FINISHED || file.name.startsWith(QUEUE_FILE)
                if (file.isFile && ours) delete(file)
            }
        }
    }

    /**
     * Run once at start, before anything is fetched. Puts files, queue and database back in step
     * after a crash, a full disk or files deleted by hand. Only touches files this class made.
     */
    suspend fun tidyUp() =
        locked {
            val files =
                if (folder.isDirectory) {
                    folder.listFiles() ?: return@locked // unreadable: better to change nothing
                } else {
                    emptyArray()
                }
            var queue = readQueue()
            val waiting = queue.mapTo(mutableSetOf()) { it.id }
            val recorded = database.downloadedSongIds().first().toSet()
            var removed = 0

            for (file in files) {
                val id = file.nameWithoutExtension
                if (!file.isFile || !isSafeId(id)) continue
                when (file.extension) {
                    PART -> if (id !in waiting) removed += delete(file)
                    in FINISHED ->
                        when {
                            id in recorded -> Unit
                            // Renamed, but the app stopped before recording it: check it again.
                            id in waiting -> move(file, File(folder, "$id.$PART"))
                            else -> removed += delete(file)
                        }
                }
            }

            val gone = recorded.filter { fileOf(it) == null }
            if (gone.isNotEmpty()) database.withTransaction { for (id in gone) setDateDownload(id, null) }
            val done = recorded.filterTo(mutableSetOf()) { fileOf(it) != null }
            if (queue.any { it.id in done }) {
                queue = queue.filterNot { it.id in done }
                writeQueue(queue)
            }
            if (removed > 0 || gone.isNotEmpty()) {
                Log.i(TAG, "Tidied up: $removed leftover files removed, ${gone.size} songs no longer on disk")
            }
        }

    private fun looksSound(
        file: File,
        length: Long,
    ): Boolean {
        if (length > 0 && file.length() != length) return false
        val start = file.inputStream().use { it.readNBytes(HEADER_BYTES) }
        return when (file.extension) {
            "webm" -> start.size >= WEBM_START.size && WEBM_START.indices.all { start[it] == WEBM_START[it] }
            "m4a" -> start.size >= HEADER_BYTES && String(start, 4, 4, Charsets.ISO_8859_1) == "ftyp"
            else -> start.isNotEmpty()
        }
    }

    private suspend fun <T> locked(block: suspend () -> T): T = withContext(Dispatchers.IO) { lock.withLock { block() } }

    private fun readQueue(): List<Track> {
        if (!queueFile.isFile) return emptyList()
        return try {
            json.decodeFromString(ListSerializer(Track.serializer()), queueFile.readText()).filter { isSafeId(it.id) }
        } catch (error: Exception) {
            Log.w(TAG, "The download queue could not be read: ${error.javaClass.simpleName}")
            emptyList()
        }
    }

    private fun writeQueue(tracks: List<Track>) {
        if (tracks.isEmpty()) {
            delete(queueFile)
            return
        }
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Could not create the downloads folder")
        val next = File(folder, "$QUEUE_FILE.tmp")
        next.writeText(json.encodeToString(ListSerializer(Track.serializer()), tracks))
        move(next, queueFile)
    }

    private fun move(
        from: File,
        to: File,
    ) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** 1 when a file was deleted, else 0. */
    private fun delete(file: File): Int {
        if (!file.exists()) return 0
        if (file.delete()) return 1
        Log.w(TAG, "Could not delete ${file.name}")
        return 0
    }

    private companion object {
        const val TAG = "download"
        const val PART = "part"
        const val QUEUE_FILE = "queue.json"
        val FINISHED = listOf("webm", "m4a", "audio")
        const val HEADER_BYTES = 12
        val WEBM_START = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())
        val json = Json { ignoreUnknownKeys = true }

        /** Ids become file names, and can come from an imported database: nothing but a plain name. */
        val safeId = Regex("[A-Za-z0-9_-]{1,64}")

        fun isSafeId(id: String) = safeId.matches(id) && id != "queue"

        fun extensionFor(mimeType: String): String =
            when (mimeType.substringBefore(';').trim().lowercase()) {
                "audio/webm" -> "webm"
                "audio/mp4" -> "m4a"
                else -> "audio"
            }
    }
}

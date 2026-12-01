/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.sync

import app.yumadesktop.platform.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** The kinds of things that are synced. */
enum class SyncPart { LIKED_SONGS, LIBRARY_SONGS, ALBUMS, ARTISTS, PLAYLISTS }

/** The items of one kind that came from an account: only these may be taken away again. */
@Serializable
data class SyncedItems(
    /** [app.yumadesktop.account.YouTubeAccount.id] of the account they were last seen in. */
    val accountId: String = "",
    val ids: Set<String> = emptySet(),
)

/**
 * What the sync has put into the library on this PC (video and browse ids). Something that is
 * not in here, such as a like made while signed out, is never removed by a sync.
 */
@Serializable
data class SyncRecord(
    val parts: Map<SyncPart, SyncedItems> = emptyMap(),
) {
    operator fun get(part: SyncPart): SyncedItems = parts[part] ?: SyncedItems()

    fun with(
        part: SyncPart,
        items: SyncedItems,
    ) = copy(parts = parts + (part to items))
}

/** Keeps the [SyncRecord] in [file], next to the database it describes. */
class SyncRecordStore(
    private val file: File,
) {
    private val mutex = Mutex()
    private var cached: SyncRecord? = null

    suspend fun read(): SyncRecord = mutex.withLock { load() }

    suspend fun update(change: (SyncRecord) -> SyncRecord) {
        mutex.withLock {
            val before = load()
            val after = change(before)
            if (after == before) return@withLock
            withContext(Dispatchers.IO) {
                file.parentFile?.mkdirs()
                val part = File(file.parentFile, "${file.name}.part")
                part.writeText(json.encodeToString(SyncRecord.serializer(), after))
                Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
            cached = after
        }
    }

    private suspend fun load(): SyncRecord =
        cached ?: withContext(Dispatchers.IO) {
            if (!file.isFile) {
                SyncRecord()
            } else {
                // Without the record nothing gets removed, which is the safe way to be wrong.
                runCatching { json.decodeFromString(SyncRecord.serializer(), file.readText()) }
                    .onFailure { Log.w("sync", "The sync record could not be read; starting a new one", it) }
                    .getOrDefault(SyncRecord())
            }
        }.also { cached = it }

    companion object {
        const val FILE_NAME = "ytm-sync.json"
        private val json = Json { ignoreUnknownKeys = true }
    }
}

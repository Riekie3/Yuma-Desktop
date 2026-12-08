/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.download

import app.yumadesktop.data.db.entities.FormatEntity
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.player.Track
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Done check of task 9.2: add, remove, tidy-up after a pretend crash, and a missing file. */
class DownloadStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private var opened: TestLibrary? = null
    private val saved get() = opened ?: TestLibrary(temp.root).also { opened = it }
    private val folder get() = File(temp.root, "downloads")
    private val store get() = DownloadStore(folder, saved.database)

    @After
    fun tearDown() {
        opened?.close()
    }

    private val one = savedTrack("aaaaaaaaaaa", "One")
    private val two = savedTrack("bbbbbbbbbbb", "Two")

    private fun format(
        length: Long,
        mimeType: String = "audio/webm",
    ) = FormatEntity(
        id = "ignored",
        itag = 251,
        mimeType = mimeType,
        codecs = "opus",
        bitrate = 151_000,
        sampleRate = 48_000,
        contentLength = length,
        loudnessDb = -3.5,
        playbackUrl = null,
    )

    private suspend fun download(
        track: Track,
        bytes: Int = 100,
    ) {
        val store = store
        store.enqueue(listOf(track))
        store.partFile(track.id).writeBytes(ByteArray(bytes) { 1 })
        assertTrue(store.complete(track, format(bytes.toLong())))
    }

    private suspend fun dateOf(id: String) = saved.database.getSongById(id)?.song?.dateDownload

    @Test
    fun aFinishedDownloadIsRecorded() =
        runBlocking {
            download(one)

            assertEquals(File(folder, "${one.id}.webm"), store.fileOf(one.id))
            assertFalse(File(folder, "${one.id}.part").exists())
            assertEquals(emptyList<Track>(), store.queued())
            assertNotNull(dateOf(one.id))
            assertEquals(setOf(one.id), store.downloadedIds.first())
            val row = saved.database.getFormatById(downloadFormatId(one.id))!!
            assertEquals(100L, row.contentLength)
            assertEquals(-3.5, row.loudnessDb!!, 0.0)
            // The song is saved with its artist, so lists can show it.
            assertEquals(listOf("Artist ${one.id}"), saved.database.getSongById(one.id)!!.artists.map { it.name })
        }

    @Test
    fun anMp4StreamIsKeptAsM4a() =
        runBlocking {
            store.partFile(one.id).writeBytes(ByteArray(10))
            assertTrue(store.complete(one, format(10, "audio/mp4; codecs=\"mp4a.40.2\"")))
            assertEquals("m4a", store.fileOf(one.id)!!.extension)
        }

    @Test
    fun aShortPartIsNotAccepted() =
        runBlocking {
            store.enqueue(listOf(one))
            store.partFile(one.id).writeBytes(ByteArray(40))

            assertFalse(store.complete(one, format(100)))

            assertNull(store.fileOf(one.id))
            assertNull(dateOf(one.id))
            assertTrue(store.partFile(one.id).exists())
            assertEquals(listOf(one), store.queued())
        }

    @Test
    fun theQueueSurvivesAndHasNoDoubles() =
        runBlocking {
            store.enqueue(listOf(one, two, one))
            store.enqueue(listOf(two))
            assertEquals(listOf(one, two), store.queued())

            download(one)
            store.enqueue(listOf(one)) // already here
            assertEquals(listOf(two), store.queued())
        }

    @Test
    fun removeDeletesTheFilesButKeepsTheSong() =
        runBlocking {
            download(one)
            store.enqueue(listOf(two))
            store.partFile(two.id).writeBytes(ByteArray(5))

            store.remove(listOf(one.id, two.id))

            assertEquals(emptyList<String>(), folder.list()!!.toList())
            assertNull(dateOf(one.id))
            assertNotNull(saved.database.getSongById(one.id))
            assertEquals(emptyList<Track>(), store.queued())
        }

    @Test
    fun tidyUpAfterAPretendCrash() =
        runBlocking {
            download(one)
            // Half a song that is still wanted, half a song nobody wants, a complete file the
            // app never recorded but still has waiting, and one it neither recorded nor wants.
            val waiting = savedTrack("ccccccccccc")
            val renamed = savedTrack("ddddddddddd")
            store.enqueue(listOf(waiting, renamed, one.copy(id = "eeeeeeeeeee")))
            store.partFile(waiting.id).writeBytes(ByteArray(5))
            store.partFile("fffffffffff").writeBytes(ByteArray(5))
            File(folder, "${renamed.id}.webm").writeBytes(ByteArray(7))
            File(folder, "ggggggggggg.m4a").writeBytes(ByteArray(7))
            File(folder, "my notes.txt").writeText("not ours")

            store.tidyUp()

            assertEquals(
                setOf("${one.id}.webm", "${waiting.id}.part", "${renamed.id}.part", "queue.json", "my notes.txt"),
                folder.list()!!.toSet(),
            )
            assertNotNull(dateOf(one.id))
            assertEquals(3, store.queued().size)
        }

    @Test
    fun aDeletedFileIsForgotten() =
        runBlocking {
            download(one)
            download(two)
            assertTrue(store.fileOf(one.id)!!.delete())

            store.tidyUp()

            assertNull(store.fileOf(one.id))
            assertNull(dateOf(one.id))
            assertEquals(setOf(two.id), store.downloadedIds.first())
        }

    @Test
    fun aDeletedFolderForgetsEverything() =
        runBlocking {
            download(one)
            assertTrue(folder.deleteRecursively())

            store.tidyUp()

            assertEquals(emptySet<String>(), store.downloadedIds.first())
        }

    @Test
    fun idsThatAreNotPlainNamesAreRefused() =
        runBlocking {
            val bad = one.copy(id = "..\\..\\x")
            store.enqueue(listOf(bad))
            assertEquals(emptyList<Track>(), store.queued())
            assertNull(store.fileOf(bad.id))
            assertTrue(runCatching { store.partFile(bad.id) }.isFailure)
            store.remove(listOf(bad.id))
        }
}

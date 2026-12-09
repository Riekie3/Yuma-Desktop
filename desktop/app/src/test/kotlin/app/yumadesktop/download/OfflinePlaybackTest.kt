/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.download

import app.yumadesktop.data.db.entities.FormatEntity
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.MpvPlayerEngine
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.StreamSource
import app.yumadesktop.player.Track
import app.yumadesktop.player.waitFor
import app.yumadesktop.sponsorblock.SponsorBlockRepository
import app.yumadesktop.sponsorblock.SponsorBlockSettings
import app.yumadesktop.sponsorblock.SponsorBlockSkipper
import app.yumadesktop.sponsorblock.segmentsToSkip
import app.yumadesktop.stream.ResolvedStream
import app.yumadesktop.stream.StreamResolveException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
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
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Done check of task 9.4: downloaded songs play and follow each other with no internet, and a
 * damaged file falls back to streaming. The real player engine plays into a silent output.
 */
class OfflinePlaybackTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val closing = mutableListOf<AutoCloseable>()
    private val saved by lazy { TestLibrary(temp.root).also { closing += it } }

    // Accents and Chinese in the path, as a Windows user name may have.
    private val folder by lazy { File(temp.root, "Muzik é 音乐") }
    private val store by lazy { DownloadStore(folder, saved.database) }
    private val tone = File(javaClass.getResource("/player/tone-3s.wav")!!.toURI())

    private val one = savedTrack("aaaaaaaaaaa", "One")
    private val two = savedTrack("bbbbbbbbbbb", "Two")

    @After
    fun tearDown() = closing.asReversed().forEach { it.close() }

    /** Saves [bytes] as the download of [track], the way the engine does. */
    private suspend fun download(
        track: Track,
        bytes: ByteArray = tone.readBytes(),
        mimeType: String = "audio/wav",
    ): File {
        store.enqueue(listOf(track))
        store.partFile(track.id).writeBytes(bytes)
        val format = FormatEntity("ignored", 251, mimeType, "opus", 151_000, 48_000, bytes.size.toLong(), -3.5, null, null)
        assertTrue(store.complete(track, format))
        return store.fileOf(track.id)!!
    }

    private suspend fun dateOf(id: String) = saved.database.getSongById(id)?.song?.dateDownload

    private fun webm(size: Int = 4_000): ByteArray {
        val bytes = ByteArray(size) { (it * 31).toByte() }
        byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()).copyInto(bytes)
        return bytes
    }

    /** The internet is gone: every address asked for fails. */
    private class NoInternet : StreamSource {
        val requests = CopyOnWriteArrayList<String>()

        override suspend fun resolve(videoId: String): ResolvedStream {
            requests += videoId
            throw StreamResolveException(StreamResolveException.Reason.NETWORK, "no internet")
        }
    }

    private fun realPlayer(
        online: StreamSource,
        notices: Notices? = null,
    ) = PlayerController(
        streams = OfflineStreamSource(store, online),
        engineFactory = { MpvPlayerEngine.create(audioOutput = "null") },
        notices = notices,
    ).also { closing += it }

    @Test
    fun downloadedSongsPlayOneAfterTheOtherWithNoInternet() =
        runBlocking {
            download(one)
            download(two)
            val online = NoInternet()
            val notices = Notices()
            val shown = CopyOnWriteArrayList<Notice>()
            val watching = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { notices.messages.collect { shown += it } }
            val player = realPlayer(online, notices)
            // SponsorBlock really tries to reach its service, through a proxy nothing listens on.
            val dead = ServerSocket(0).use { it.localPort }
            val unreachable = OkHttpClient.Builder().proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", dead))).build()
            SponsorBlockSkipper(
                player = player,
                lookup = SponsorBlockRepository(unreachable)::segmentsToSkip,
                settings = flowOf(SponsorBlockSettings.Default.copy(enabled = true)),
                notices = notices,
            ).also { closing += it }

            player.play(listOf(one, two))
            waitFor("the first song playing", 10_000) { player.state.value.status == PlaybackStatus.PLAYING }
            assertEquals(one.id, player.state.value.track?.id)
            waitFor("the second song playing", 15_000) {
                player.state.value.track?.id == two.id && player.state.value.status == PlaybackStatus.PLAYING
            }
            waitFor("the second song's end", 15_000) { player.state.value.status == PlaybackStatus.ENDED }

            assertNull(player.state.value.problem)
            assertEquals("nothing was asked of the internet", emptyList<String>(), online.requests.toList())
            assertEquals("no messages on screen", emptyList<Notice>(), shown.toList())
            assertNotNull(dateOf(one.id))
            watching.cancel()
        }

    @Test
    fun theRecordedLoudnessComesWithTheFile() =
        runBlocking {
            val file = download(one)
            val online = NoInternet()

            val stream = OfflineStreamSource(store, online).resolve(one.id)

            assertEquals(file.absolutePath, stream.url)
            assertEquals(emptyMap<String, String>(), stream.headers)
            assertEquals(-3.5, stream.loudnessDb!!, 0.0)
            assertEquals(emptyList<String>(), online.requests.toList())
        }

    @Test
    fun aDamagedOrDeletedFileIsForgottenAndTheSongIsStreamed() =
        runBlocking {
            val damages: Map<String, (File) -> Unit> =
                mapOf(
                    "cut short" to { file -> file.writeBytes(file.readBytes().copyOf(100)) },
                    "overwritten" to { file -> file.writeBytes(ByteArray(file.length().toInt())) },
                    "deleted by hand" to { file -> assertTrue(file.delete()) },
                )
            for ((what, damage) in damages) {
                val file = download(one, webm(), "audio/webm")
                // A song waiting to be fetched again keeps its part file.
                val part = File(folder, "${one.id}.part").apply { writeText("half") }
                damage(file)
                val online = FakeStreams()

                val stream = OfflineStreamSource(store, online).resolve(one.id)

                assertEquals(what, "https://x.test/${one.id}", stream.url)
                assertEquals(what, listOf(one.id), online.requests.toList())
                assertNull(what, dateOf(one.id))
                assertFalse(what, file.exists())
                assertTrue(what, part.exists())
                assertTrue(what, part.delete())
            }
        }

    @Test
    fun anM4aFileIsCheckedTheSameWay() =
        runBlocking {
            val sound = ByteArray(200).also { "ftypM4A ".toByteArray().copyInto(it, 4) }
            download(one, sound, "audio/mp4")
            assertNotNull(store.offlineCopy(one.id))

            store.fileOf(one.id)!!.writeBytes(ByteArray(200))

            assertNull(store.offlineCopy(one.id))
            assertNull(dateOf(one.id))
        }

    @Test
    fun aFileThePlayerCannotReadIsStreamedInstead() =
        runBlocking {
            // The right start and length, nonsense inside: only the player can tell.
            val file = download(one, webm(), "audio/webm")
            val asked = CopyOnWriteArrayList<String>()
            val online =
                StreamSource { id ->
                    asked += id
                    ResolvedStream(id, tone.absolutePath, emptyMap(), 251, "audio/wav", 150_000, 3_000, null, Long.MAX_VALUE, "TEST", "anon")
                }
            val player = realPlayer(online)

            player.play(listOf(one))
            waitFor("the streamed copy playing", 15_000) {
                asked.isNotEmpty() && player.state.value.status == PlaybackStatus.PLAYING
            }
            waitFor("its end", 15_000) { player.state.value.status == PlaybackStatus.ENDED }

            assertEquals(listOf(one.id), asked.toList())
            assertNull(player.state.value.problem)
            assertTrue("the file is kept", file.exists())
            assertNotNull(dateOf(one.id))
        }

    @Test
    fun whenItCannotBeStreamedEitherTheFileIsTriedAgain() =
        runBlocking {
            // As when the sound device drops out while there is no internet.
            download(one)
            val online = NoInternet()
            val engine = FakeEngine()
            val player = PlayerController(OfflineStreamSource(store, online), { engine }).also { closing += it }

            player.play(listOf(one))
            waitFor("the first load") { engine.loads.size == 1 }
            engine.fail()
            waitFor("the second load") { engine.loads.size == 2 }

            assertEquals(listOf(one.id), online.requests.toList())
            assertEquals(engine.loads[0], engine.loads[1])
            assertNull(player.state.value.problem)
        }

    @Test
    fun aSongThatWasNotDownloadedIsStreamed() =
        runBlocking {
            val online = FakeStreams()
            val source = OfflineStreamSource(store, online)

            assertEquals("https://x.test/${one.id}", source.resolve(one.id).url)
            source.invalidate(one.id)

            assertEquals(listOf(one.id), online.invalidated.toList())
        }
}

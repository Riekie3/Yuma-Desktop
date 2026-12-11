/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.download

import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.stream.ResolvedStream
import app.yumadesktop.stream.StreamResolveException
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * Done check of task 9.3, against a pretend media server on this computer: resume, an expired
 * address, refusals (bot check, slow down, sign-in), a lost connection, a full disk, pause,
 * cancel and retry. Parts are 1,000 bytes here instead of 1 MB.
 */
class DownloadEngineTest {
    @get:Rule
    val temp = TemporaryFolder()

    /** Serves each song's bytes by range, like YouTube's media servers. */
    private inner class PretendServer {
        val songs = mutableMapOf<String, ByteArray>()

        /** Tokens the server still accepts; others get 403 (an expired address). */
        val validTokens: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** Ranges asked for, as "id:start". */
        val requests = CopyOnWriteArrayList<String>()

        /** Answers instead of the bytes: (id, start) to a status code, or null to serve. */
        @Volatile
        var override: (String, Long) -> Int? = { _, _ -> null }

        /** When true, the next part is cut off halfway (a lost connection). */
        @Volatile
        var dropNext = false

        @Volatile
        var partDelayMs = 0L

        private val server =
            HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
                createContext("/") { exchange ->
                    exchange.use {
                        val id = exchange.requestURI.path.removePrefix("/")
                        val token = Regex("t=(\\d+)").find(exchange.requestURI.query.orEmpty())?.groupValues?.get(1)?.toInt()
                        val bytes = songs[id]
                        val range = Regex("bytes=(\\d+)-(\\d+)").find(exchange.requestHeaders.getFirst("Range").orEmpty())
                        if (bytes == null || range == null) {
                            exchange.sendResponseHeaders(400, -1)
                            return@use
                        }
                        val start = range.groupValues[1].toLong()
                        val end = minOf(range.groupValues[2].toLong(), bytes.size - 1L)
                        requests += "$id:$start"
                        val code =
                            override(id, start) ?: when {
                                token !in validTokens -> 403
                                start >= bytes.size -> 416
                                else -> null
                            }
                        if (code != null) {
                            exchange.sendResponseHeaders(code, -1)
                            return@use
                        }
                        if (partDelayMs > 0) Thread.sleep(partDelayMs)
                        val length = end - start + 1
                        exchange.responseHeaders.set("Content-Range", "bytes $start-$end/${bytes.size}")
                        exchange.sendResponseHeaders(206, length)
                        val body = bytes.copyOfRange(start.toInt(), end.toInt() + 1)
                        if (dropNext) {
                            dropNext = false
                            exchange.responseBody.write(body, 0, body.size / 2)
                            exchange.responseBody.flush()
                            return@use // closes early: the client sees the connection end
                        }
                        exchange.responseBody.write(body)
                    }
                }
                start()
            }

        fun url(
            id: String,
            token: Int,
        ) = "http://127.0.0.1:${server.address.port}/$id?t=$token&clen=${songs.getValue(id).size}"

        fun stop() = server.stop(0)
    }

    /** Hands out addresses on the pretend server; each new one has a new token. */
    private inner class PretendStreams : DownloadStreams {
        val resolves = AtomicInteger()
        val invalidated = CopyOnWriteArrayList<String>()

        @Volatile
        var refuse: (String) -> StreamResolveException.Reason? = { null }

        override suspend fun resolve(videoId: String): ResolvedStream {
            resolves.incrementAndGet()
            refuse(videoId)?.let { throw StreamResolveException(it, "pretend refusal") }
            val token = tokens.incrementAndGet()
            server.validTokens += token
            return ResolvedStream(
                videoId = videoId,
                url = server.url(videoId, token),
                headers = mapOf("User-Agent" to "test"),
                itag = 251,
                mimeType = "audio/webm; codecs=\"opus\"",
                bitrate = 150_000,
                durationMs = 200_000,
                loudnessDb = -2.0,
                expiresAtMs = Long.MAX_VALUE,
                client = "TEST",
                authFingerprint = "",
            )
        }

        override fun invalidate(videoId: String) {
            invalidated += videoId
        }
    }

    private val tokens = AtomicInteger()
    private val server = PretendServer()
    private val streams = PretendStreams()
    private val saved by lazy { TestLibrary(temp.root) }
    private val store by lazy { DownloadStore(File(temp.root, "downloads"), saved.database) }

    @Volatile
    private var free = Long.MAX_VALUE
    private val engines = mutableListOf<DownloadEngine>()

    private fun engine(parallel: Int = 2) =
        DownloadEngine(
            store,
            streams,
            OkHttpClient(),
            freeBytes = { free },
            maxParallel = parallel,
            partBytes = 1_000,
            retryDelayMs = 10,
            lookupRetryDelayMs = 10,
        ).also { engines += it }

    @After
    fun tearDown() {
        engines.forEach { it.close() }
        server.stop()
        saved.close()
    }

    private fun song(
        id: String,
        size: Int = 2_500,
    ) = savedTrack(id).also { server.songs[id] = Random(id.hashCode()).nextBytes(size) }

    private suspend fun DownloadEngine.await(
        what: String,
        test: (DownloadQueueState) -> Boolean,
    ): DownloadQueueState =
        try {
            withTimeout(10_000) { state.first(test) }
        } catch (error: Exception) {
            throw AssertionError("waited for $what, state ${state.value}", error)
        }

    private suspend fun assertDownloaded(id: String) {
        val file = store.fileOf(id) ?: throw AssertionError("$id has no file")
        assertArrayEquals("$id: same bytes as the server", server.songs.getValue(id), file.readBytes())
        assertTrue("$id recorded", store.isDownloaded(id))
    }

    @Test
    fun downloadsSongsInPartsAndRecordsThem() =
        runBlocking {
            val one = song("aaaaaaaaaaa")
            val two = song("bbbbbbbbbbb", size = 1_000)
            val engine = engine()
            engine.start().join()
            engine.download(listOf(one, two)).join()
            engine.await("both done") { it.items.isEmpty() }

            assertDownloaded(one.id)
            assertDownloaded(two.id)
            assertEquals(listOf("${one.id}:0", "${one.id}:1000", "${one.id}:2000"), server.requests.filter { it.startsWith(one.id) })
            assertEquals(emptyList<Any>(), store.queued())
            val row = saved.database.getFormatById(downloadFormatId(one.id))!!
            assertEquals("audio/webm", row.mimeType)
            assertEquals("opus", row.codecs)
            assertEquals(2_500L, row.contentLength)
        }

    @Test
    fun aHalfFileIsContinuedAfterARestart() =
        runBlocking {
            val one = song("aaaaaaaaaaa")
            // The last run got 1,200 bytes, then the app closed.
            store.enqueue(listOf(one))
            store.partFile(one.id).writeBytes(server.songs.getValue(one.id).copyOf(1_200))

            val engine = engine()
            engine.start()
            engine.await("done") { it.items.isEmpty() && store.fileOf(one.id) != null }

            assertDownloaded(one.id)
            assertEquals(listOf("${one.id}:1200", "${one.id}:2200"), server.requests.toList())
        }

    @Test
    fun anExpiredAddressIsRenewedAndContinuesFromTheSameByte() =
        runBlocking {
            val one = song("aaaaaaaaaaa")
            server.override = { _, start ->
                if (start == 1_000L) server.validTokens.remove(1) // the first address expires
                null
            }
            val engine = engine()
            engine.start()
            engine.download(listOf(one))
            engine.await("done") { it.items.isEmpty() && store.fileOf(one.id) != null }

            assertDownloaded(one.id)
            assertEquals(2, streams.resolves.get())
            assertEquals(listOf(one.id), streams.invalidated.toList())
            assertEquals(listOf("${one.id}:0", "${one.id}:1000", "${one.id}:1000", "${one.id}:2000"), server.requests.toList())
        }

    @Test
    fun aBotCheckStopsTheWholeQueueUntilResumed() =
        runBlocking {
            val one = song("aaaaaaaaaaa")
            val two = song("bbbbbbbbbbb")
            streams.refuse = { StreamResolveException.Reason.BOT_CHECK }
            val engine = engine(parallel = 1)
            engine.start()
            engine.download(listOf(one, two))
            val stopped = engine.await("stopped") { it.stopped != null }

            assertEquals(QueueStop.BOT_CHECK, stopped.stopped)
            assertEquals(listOf(DownloadStatus.QUEUED, DownloadStatus.QUEUED), stopped.items.map { it.status })
            Thread.sleep(200)
            assertEquals("asked once, then stopped", 1, streams.resolves.get())
            assertEquals(emptyList<String>(), server.requests.toList())

            streams.refuse = { null }
            engine.resumeAll()
            engine.await("both done") { it.items.isEmpty() && it.stopped == null }
            assertDownloaded(one.id)
            assertDownloaded(two.id)
        }

    @Test
    fun aRequestToSlowDownStopsTheQueue() =
        runBlocking {
            val one = song("aaaaaaaaaaa")
            server.override = { _, start -> if (start == 1_000L) 429 else null }
            val engine = engine()
            engine.start()
            engine.download(listOf(one))
            assertEquals(QueueStop.RATE_LIMITED, engine.await("stopped") { it.stopped != null }.stopped)
            Thread.sleep(200)
            assertEquals("no more requests", 2, server.requests.size)
            assertEquals("the first part is kept", 1_000L, store.partFile(one.id).length())
        }

    @Test
    fun aLostConnectionStopsTheQueueAndKeepsWhatCame() =
        runBlocking {
            val one = song("aaaaaaaaaaa")
            server.override = { _, start ->
                if (start == 1_000L) server.dropNext = true
                null
            }
            val engine = engine()
            engine.start()
            engine.download(listOf(one))
            assertEquals(QueueStop.NETWORK, engine.await("stopped") { it.stopped != null }.stopped)
            val kept = store.partFile(one.id).length()
            assertTrue("kept the first part and some of the second: $kept", kept in 1_000..1_999)

            server.override = { _, _ -> null }
            engine.resumeAll()
            engine.await("done") { it.items.isEmpty() && store.fileOf(one.id) != null }
            assertDownloaded(one.id)
            assertTrue("continued from $kept", "${one.id}:$kept" in server.requests)
        }

    @Test
    fun aFullDiskStopsTheQueueBeforeAnythingIsFetched() =
        runBlocking {
            val one = song("aaaaaaaaaaa")
            free = DownloadEngine.RESERVE_BYTES + 100 // not enough for 2,500 bytes plus the reserve
            val engine = engine()
            engine.start()
            engine.download(listOf(one))
            assertEquals(QueueStop.DISK_FULL, engine.await("stopped") { it.stopped != null }.stopped)
            assertEquals(emptyList<String>(), server.requests.toList())

            free = Long.MAX_VALUE
            engine.resumeAll()
            engine.await("done") { it.items.isEmpty() && store.fileOf(one.id) != null }
            assertDownloaded(one.id)
        }

    @Test
    fun aSongThatIsGoneFailsAloneAndCanBeRetried() =
        runBlocking {
            val one = song("aaaaaaaaaaa")
            val two = song("bbbbbbbbbbb")
            streams.refuse = { if (it == one.id) StreamResolveException.Reason.UNAVAILABLE else null }
            val engine = engine()
            engine.start()
            engine.download(listOf(one, two))
            val state = engine.await("one failed, two done") { s -> s.items.size == 1 && s.items[0].status == DownloadStatus.FAILED }
            assertEquals(DownloadProblem.UNAVAILABLE, state.items.single().problem)
            assertNull(state.stopped)
            assertDownloaded(two.id)

            streams.refuse = { null }
            engine.retry(listOf(one.id))
            engine.await("done") { it.items.isEmpty() && store.fileOf(one.id) != null }
            assertDownloaded(one.id)
        }

    @Test
    fun aPassingNoStreamAnswerIsAskedAgainButAGoneSongIsNot() =
        runBlocking {
            val flaky = song("ccccccccccc")
            val gone = song("ddddddddddd")
            val hopeless = song("eeeeeeeeeee")
            val asked = java.util.concurrent.ConcurrentHashMap<String, AtomicInteger>()
            streams.refuse = {
                val n = asked.getOrPut(it) { AtomicInteger() }.incrementAndGet()
                when {
                    it == flaky.id && n <= 2 -> StreamResolveException.Reason.NO_STREAM
                    it == gone.id -> StreamResolveException.Reason.UNAVAILABLE
                    it == hopeless.id -> StreamResolveException.Reason.NO_STREAM
                    else -> null
                }
            }
            val engine = engine()
            engine.start()
            engine.download(listOf(flaky, gone, hopeless))
            val state =
                engine.await("two failed, flaky done") { s ->
                    s.items.size == 2 && s.items.all { it.status == DownloadStatus.FAILED }
                }
            assertDownloaded(flaky.id)
            assertEquals(3, asked.getValue(flaky.id).get())
            assertEquals(1, asked.getValue(gone.id).get())
            assertEquals(3, asked.getValue(hopeless.id).get())
            assertEquals(DownloadProblem.UNAVAILABLE, state.items.first { it.track.id == gone.id }.problem)
            assertEquals(DownloadProblem.NO_STREAM, state.items.first { it.track.id == hopeless.id }.problem)
        }

    @Test
    fun threeSignInRefusalsInARowStopTheQueue() =
        runBlocking {
            val songs = listOf("aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc", "ddddddddddd").map { song(it) }
            streams.refuse = { StreamResolveException.Reason.SIGN_IN_REQUIRED }
            val engine = engine(parallel = 1)
            engine.start()
            engine.download(songs)
            val state = engine.await("stopped") { it.stopped != null }
            assertEquals(QueueStop.SIGN_IN_REQUIRED, state.stopped)
            assertEquals(
                listOf(DownloadStatus.FAILED, DownloadStatus.FAILED, DownloadStatus.FAILED, DownloadStatus.QUEUED),
                state.items.map { it.status },
            )
        }

    @Test
    fun pauseResumeAndCancel() =
        runBlocking {
            val one = song("aaaaaaaaaaa", size = 10_000)
            val two = song("bbbbbbbbbbb", size = 10_000)
            server.partDelayMs = 50
            val engine = engine()
            engine.start()
            engine.download(listOf(one, two))
            engine.await("both under way") { s -> s.items.size == 2 && s.items.all { it.bytes > 0 } }

            engine.pause(listOf(one.id))
            assertEquals(DownloadStatus.PAUSED, engine.state.value.items.first { it.track.id == one.id }.status)
            engine.cancel(listOf(two.id)).join()
            assertEquals(listOf(one.id), engine.state.value.items.map { it.track.id })
            assertTrue("cancelled song's half file deleted", !File(store.folder, "${two.id}.part").exists())
            assertEquals(listOf(one), store.queued())
            // A request already on its way when the pause came may still arrive; let it land first.
            Thread.sleep(300)
            val requestsWhilePaused = server.requests.size
            Thread.sleep(300)
            assertEquals("nothing fetched while paused", requestsWhilePaused, server.requests.size)

            server.partDelayMs = 0
            engine.resume(listOf(one.id))
            engine.await("done") { it.items.isEmpty() && store.fileOf(one.id) != null }
            assertDownloaded(one.id)
            assertNull(store.fileOf(two.id))
        }

    @Test
    fun atMostTwoSongsAtOnce() =
        runBlocking {
            val songs = (1..5).map { song("song$it-xxxx", size = 5_000) }
            server.partDelayMs = 20
            val engine = engine()
            engine.start()
            engine.download(songs)
            var most = 0
            withTimeout(15_000) {
                engine.state.first { s ->
                    most = maxOf(most, s.items.count { it.status == DownloadStatus.RUNNING })
                    s.items.isEmpty() && songs.all { store.fileOf(it.id) != null }
                }
            }
            assertEquals(2, most)
            songs.forEach { assertDownloaded(it.id) }
        }

    @Test
    fun theQueueComesBackAfterARestart() =
        runBlocking {
            val one = song("aaaaaaaaaaa")
            val first = engine()
            first.start()
            first.pauseAll() // stop before anything happens, like closing the app
            first.download(listOf(one)).join()
            first.close()

            val second = engine()
            second.start()
            second.await("done") { it.items.isEmpty() && store.fileOf(one.id) != null }
            assertDownloaded(one.id)
        }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.download

import app.yumadesktop.network.AppNetwork
import app.yumadesktop.network.NetworkConfig
import app.yumadesktop.network.ProxyConfig
import app.yumadesktop.player.MpvPlayerEngine
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerEvent
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.stream.AudioQuality
import app.yumadesktop.stream.ResolvedStream
import app.yumadesktop.stream.StreamResolver
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.innertube.SearchFilter
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.Proxy
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Task 9.1 spike, against the real YouTube Music, signed out. For ONE song (kept to one so the
 * check stays gentle):
 *  1. resolves its stream as playback does,
 *  2. fetches the whole file in 1 MB ranged parts (as Android's downloader does),
 *  3. only with the environment variable YUMA_SPIKE_WHOLE=1: fetches it again in one request,
 *     for comparison (stopped after [WHOLE_LIMIT_S] seconds),
 *  4. makes the internet unreachable for the app (a dead proxy for the app and for Java) and
 *     plays the saved file to the end in the app's player, at 4x speed with silent output.
 *
 * Run: `gradlew :app:networkTest --tests "*DownloadSpikeNetworkTest*"`
 * (another song: `-Dyuma.spikeQuery="..."` is not passed through; edit [QUERY]).
 */
class DownloadSpikeNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    private data class Fetch(
        val code: String,
        val bytes: Long,
        val ms: Long,
        val parts: Int = 1,
        val slowestPartMs: Long = 0,
        val complete: Boolean,
    ) {
        val kbPerS: Long get() = if (ms == 0L) 0 else bytes * 1000 / 1024 / ms
    }

    @Test
    fun downloadsOneSongAndPlaysItOffline() =
        runBlocking {
            val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
            val network = AppNetwork()
            val session = YouTubeSession(settings)
            val resolver = StreamResolver(session, temp.newFolder("cache"))
            try {
                session.prepare()
                assertNull("spike runs signed out", YouTube.cookie)
                val song =
                    YouTube
                        .search(QUERY, SearchFilter.FILTER_SONG)
                        .getOrThrow()
                        .items
                        .filterIsInstance<SongItem>()
                        .first()
                val stream = resolver.resolve(song.id, AudioQuality.AUTO)
                val clen = stream.url.toHttpUrl().queryParameter("clen")?.toLongOrNull()
                val minutesLeft = (stream.expiresAtMs - System.currentTimeMillis()) / 60_000
                println("SPIKE song: ${song.title} (${song.id}), $stream")
                println("SPIKE clen=$clen bytes, address valid for $minutesLeft more minutes, headers=${stream.headers.keys}")
                assertNotNull("stream URL carries its length (clen)", clen)

                val client = network.client.newBuilder().readTimeout(30, TimeUnit.SECONDS).build()

                val partsFile = File(temp.root, "${song.id}.parts")
                val parts = fetchInParts(client, stream, clen!!, partsFile)
                println("SPIKE ranged parts: $parts, ${parts.kbPerS} KB/s")

                // Slow (YouTube holds it to about playing speed, DECISIONS.md 9.1): only on request.
                val wholeFile = File(temp.root, "${song.id}.whole")
                val whole =
                    if (System.getenv("YUMA_SPIKE_WHOLE") == "1") {
                        fetchWhole(client, stream, wholeFile).also { println("SPIKE one request: $it, ${it.kbPerS} KB/s") }
                    } else {
                        Fetch("skipped", 0, 0, complete = false)
                    }

                assertTrue("ranged fetch completed: $parts", parts.complete)
                assertEquals("file is exactly clen long", clen, partsFile.length())
                val magic = partsFile.inputStream().use { it.readNBytes(12) }
                val container =
                    when {
                        magic.take(4) == listOf(0x1A, 0x45, 0xDF, 0xA3).map { it.toByte() } -> "WebM (Matroska)"
                        String(magic, 4, 4, Charsets.ISO_8859_1) == "ftyp" -> "MP4 (${String(magic, 8, 4, Charsets.ISO_8859_1)})"
                        else -> "unknown " + magic.joinToString(" ") { "%02x".format(it) }
                    }
                println("SPIKE container: $container, mime ${stream.mimeType}, itag ${stream.itag}, ${stream.bitrate / 1000} kbps")
                if (whole.complete) {
                    println("SPIKE both files identical: ${sha256(partsFile) == sha256(wholeFile)}")
                }

                // From here on the app cannot reach the internet.
                val dead = ServerSocket(0).use { it.localPort } // nothing listens there any more
                network.apply(NetworkConfig(proxy = ProxyConfig(Proxy.Type.HTTP, "127.0.0.1", dead)))
                val offline =
                    withContext(Dispatchers.IO) {
                        runCatching {
                            network.client
                                .newCall(Request.Builder().url("https://music.youtube.com/").build())
                                .execute()
                                .close()
                        }.exceptionOrNull()
                    }
                println("SPIKE app network now: ${offline?.javaClass?.simpleName ?: "STILL ONLINE"}")
                assertTrue("app cannot reach YouTube Music", offline is IOException)
                val searchOffline = YouTube.search(QUERY, SearchFilter.FILTER_SONG)
                assertTrue("YouTube search fails offline", searchOffline.isFailure)

                val played = playToTheEnd(partsFile)
                println("SPIKE offline play: $played")
            } finally {
                network.apply(NetworkConfig())
                settings.close()
            }
        }

    /** As Android's downloader: one request per 1 MB part, with the player's headers. */
    private suspend fun fetchInParts(
        client: OkHttpClient,
        stream: ResolvedStream,
        length: Long,
        target: File,
    ): Fetch =
        withContext(Dispatchers.IO) {
            val started = System.nanoTime()
            var position = 0L
            var parts = 0
            var slowest = 0L
            var code = "206"
            target.outputStream().buffered().use { out ->
                while (position < length) {
                    val end = minOf(position + PART - 1, length - 1)
                    val partStarted = System.nanoTime()
                    val request =
                        Request
                            .Builder()
                            .url(stream.url)
                            .apply { stream.headers.forEach { (name, value) -> header(name, value) } }
                            .header("Accept-Encoding", "identity")
                            .header("Range", "bytes=$position-$end")
                            .build()
                    val got =
                        try {
                            client.newCall(request).execute().use { response ->
                                if (response.code != 206) {
                                    code = "${response.code} at part ${parts + 1}"
                                    -1L
                                } else {
                                    response.body!!.byteStream().copyTo(out)
                                }
                            }
                        } catch (error: IOException) {
                            code = "${error.javaClass.simpleName} at part ${parts + 1}: ${error.message}"
                            -1L
                        }
                    if (got < 0) break
                    if (got != end - position + 1) {
                        code = "short part ${parts + 1}: $got of ${end - position + 1}"
                        position += got
                        break
                    }
                    position += got
                    parts++
                    slowest = maxOf(slowest, (System.nanoTime() - partStarted) / 1_000_000)
                }
            }
            Fetch(code, position, (System.nanoTime() - started) / 1_000_000, parts, slowest, complete = position == length)
        }

    /** The whole file in one request, stopped after [WHOLE_LIMIT_S] seconds. */
    private suspend fun fetchWhole(
        client: OkHttpClient,
        stream: ResolvedStream,
        target: File,
    ): Fetch =
        withContext(Dispatchers.IO) {
            val started = System.nanoTime()
            val deadline = started + WHOLE_LIMIT_S * 1_000_000_000
            val request =
                Request
                    .Builder()
                    .url(stream.url)
                    .apply { stream.headers.forEach { (name, value) -> header(name, value) } }
                    .header("Accept-Encoding", "identity")
                    .build()
            var bytes = 0L
            var code = "?"
            var complete = false
            try {
                client.newCall(request).execute().use { response ->
                    code = response.code.toString()
                    val expected = response.body?.contentLength() ?: -1
                    if (response.isSuccessful) {
                        target.outputStream().buffered().use { out ->
                            val input = response.body!!.byteStream()
                            val buffer = ByteArray(64 * 1024)
                            while (System.nanoTime() < deadline) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                out.write(buffer, 0, read)
                                bytes += read
                            }
                        }
                        complete = expected >= 0 && bytes == expected
                        if (!complete && System.nanoTime() >= deadline) code += " (stopped after $WHOLE_LIMIT_S s)"
                    }
                }
            } catch (error: IOException) {
                code = "${error.javaClass.simpleName}: ${error.message}"
            }
            Fetch(code, bytes, (System.nanoTime() - started) / 1_000_000, complete = complete)
        }

    private suspend fun playToTheEnd(file: File): String {
        val engine = MpvPlayerEngine.create(audioOutput = "null")
        try {
            val events = mutableListOf<PlayerEvent>()
            return coroutineScopeEvents(engine, events) {
                val started = System.nanoTime()
                engine.load(file.absolutePath)
                withTimeout(15_000) { engine.status.first { it == PlaybackStatus.PLAYING } }
                val duration = withTimeout(10_000) { engine.durationMs.first { it != null } }!!
                engine.setSpeed(4f)
                withTimeout(duration / 4 + 60_000) { engine.status.first { it == PlaybackStatus.ENDED } }
                val tookS = (System.nanoTime() - started) / 1_000_000_000
                assertTrue("full song, not a preview ($duration ms)", duration > 60_000)
                assertTrue("reached the end: ${engine.positionMs.value} of $duration ms", engine.positionMs.value >= duration - 1_000)
                // The end event can arrive just after the status changes.
                withTimeout(5_000) { while (synchronized(events) { PlayerEvent.Ended !in events }) kotlinx.coroutines.delay(50) }
                assertEquals("only the end event", listOf<PlayerEvent>(PlayerEvent.Ended), synchronized(events) { events.toList() })
                "played all ${duration / 1000} s to the end in $tookS s at 4x, events $events"
            }
        } finally {
            engine.close()
        }
    }

    private suspend fun <T> coroutineScopeEvents(
        engine: MpvPlayerEngine,
        into: MutableList<PlayerEvent>,
        block: suspend () -> T,
    ): T =
        kotlinx.coroutines.coroutineScope {
            val watcher = launch(start = CoroutineStart.UNDISPATCHED) { engine.events.collect { synchronized(into) { into += it } } }
            try {
                block()
            } finally {
                watcher.cancel()
            }
        }

    private fun sha256(file: File): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val QUERY = "Adele Someone Like You"
        const val PART = 1024L * 1024L
        const val WHOLE_LIMIT_S = 180L
    }
}

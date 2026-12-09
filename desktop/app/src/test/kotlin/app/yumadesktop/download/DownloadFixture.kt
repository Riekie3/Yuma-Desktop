/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.download

import app.yumadesktop.library.TestLibrary
import app.yumadesktop.notice.Notices
import app.yumadesktop.stream.ResolvedStream
import app.yumadesktop.stream.StreamResolveException
import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Real download parts around a pretend media server, for screen tests. Every song is
 * [SONG_BYTES] long and fetched in two parts; a held song stops at half way.
 */
class DownloadFixture(
    folder: File,
    saved: TestLibrary,
    notices: Notices? = null,
    free: () -> Long = { Long.MAX_VALUE },
) : AutoCloseable {
    private val held = ConcurrentHashMap<String, CountDownLatch>()

    /** Songs YouTube will not give. */
    val unavailable: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val threads = Executors.newCachedThreadPool()

    private val server =
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            executor = threads
            createContext("/") { exchange ->
                exchange.use {
                    val id = exchange.requestURI.path.removePrefix("/")
                    val range = Regex("bytes=(\\d+)-(\\d+)").find(exchange.requestHeaders.getFirst("Range").orEmpty())!!
                    val start = range.groupValues[1].toInt()
                    val end = minOf(range.groupValues[2].toInt(), SONG_BYTES - 1)
                    if (start > 0) held[id]?.await(30, TimeUnit.SECONDS)
                    exchange.responseHeaders.set("Content-Range", "bytes $start-$end/$SONG_BYTES")
                    exchange.sendResponseHeaders(206, (end - start + 1).toLong())
                    exchange.responseBody.write(song().copyOfRange(start, end + 1))
                }
            }
            start()
        }

    private val streams =
        object : DownloadStreams {
            override suspend fun resolve(videoId: String): ResolvedStream {
                if (videoId in unavailable) {
                    throw StreamResolveException(StreamResolveException.Reason.UNAVAILABLE, "pretend")
                }
                return ResolvedStream(
                    videoId, "http://127.0.0.1:${server.address.port}/$videoId?clen=$SONG_BYTES", emptyMap(), 251,
                    "audio/webm", 150_000, 200_000, -2.0, Long.MAX_VALUE, "TEST", "",
                )
            }

            override fun invalidate(videoId: String) = Unit
        }

    val folder = File(folder, "downloads")
    val store = DownloadStore(this.folder, saved.database)
    val engine =
        DownloadEngine(store, streams, OkHttpClient(), freeBytes = { free() }, partBytes = SONG_BYTES / 2L, retryDelayMs = 10)
    val downloads = Downloads(store, engine, notices)

    /** The song stops half way until [release]. */
    fun hold(vararg ids: String) = ids.forEach { held[it] = CountDownLatch(1) }

    fun release(vararg ids: String) = ids.forEach { held.remove(it)?.countDown() }

    override fun close() {
        held.values.forEach { it.countDown() }
        downloads.close()
        engine.close()
        server.stop(0)
        threads.shutdownNow()
    }

    private fun song(): ByteArray {
        val bytes = ByteArray(SONG_BYTES) { (it % 251).toByte() }
        byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()).copyInto(bytes)
        return bytes
    }

    companion object {
        const val SONG_BYTES = 2_000
    }
}

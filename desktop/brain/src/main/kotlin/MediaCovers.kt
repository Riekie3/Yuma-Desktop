/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The cover in Windows' media overlay (step R7.3). Windows takes the picture only as an address,
// so it gets one on this PC that hands out the file of Covers.kt: the proxy settings apply, and
// the saved cover of a downloaded song shows without the internet.
package app.yumadesktop.brain

import app.yumadesktop.media.MediaInfo
import app.yumadesktop.media.SystemMediaControls
import app.yumadesktop.platform.Log
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.concurrent.Executors

private const val TAG = "media"

/** How long Windows waits for a picture that still has to be fetched. */
private const val FETCH_WAIT_MS = 15_000L

/** Addresses kept: the song shown and a few before it. */
private const val KEPT = 8

/**
 * Serves the pictures of [cover] on this computer only, each under a random name. The same
 * picture keeps its address, so Windows is not told to read it again for nothing.
 */
internal class CoverServer(
    private val cover: suspend (String) -> File?,
) : AutoCloseable {
    private val random = SecureRandom()
    private val threads =
        Executors.newCachedThreadPool { task -> Thread(task, "media-cover").apply { isDaemon = true } }

    /** Picture address to the name it is served under; guarded by this. */
    private val names =
        object : LinkedHashMap<String, String>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean = size > KEPT
        }
    private var server: HttpServer? = null
    private var closed = false

    /** An address on this computer for the picture at [url]; null when that cannot be offered. */
    @Synchronized
    fun address(url: String): String? {
        if (closed) return null
        return try {
            val running =
                server ?: HttpServer.create(InetSocketAddress(InetAddress.getByName(HOST), 0), 0).also {
                    it.createContext("/") { exchange -> serve(exchange) }
                    it.executor = threads
                    it.start()
                    server = it
                }
            val name = names[url] ?: ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
            names[url] = name
            "http://$HOST:${running.address.port}/$name"
        } catch (error: IOException) {
            Log.w(TAG, "No address for the cover: ${error.javaClass.simpleName}")
            null
        }
    }

    @Synchronized
    private fun urlOf(name: String): String? = names.entries.firstOrNull { it.value == name }?.key

    private fun serve(exchange: HttpExchange) {
        try {
            val method = exchange.requestMethod
            val url = urlOf(exchange.requestURI.path.removePrefix("/"))
            val file =
                if (url == null || method !in setOf("GET", "HEAD")) {
                    null
                } else {
                    runBlocking { withTimeoutOrNull(FETCH_WAIT_MS) { cover(url) } }
                }
            if (file == null) {
                exchange.sendResponseHeaders(404, -1)
                return
            }
            val bytes = file.readBytes()
            exchange.responseHeaders.add("Content-Type", kindOf(bytes))
            if (method == "HEAD") {
                exchange.responseHeaders.add("Content-Length", bytes.size.toString())
                exchange.sendResponseHeaders(200, -1)
            } else {
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.write(bytes)
            }
        } catch (error: Exception) {
            Log.w(TAG, "The cover was not handed out: ${error.javaClass.simpleName}")
        } finally {
            exchange.close()
        }
    }

    @Synchronized
    override fun close() {
        closed = true
        server?.stop(0)
        server = null
        threads.shutdownNow()
    }

    private companion object {
        const val HOST = "127.0.0.1"

        /** The cache keeps pictures without a file ending, so their first bytes say what they are. */
        fun kindOf(bytes: ByteArray): String {
            fun at(from: Int, text: String) =
                bytes.size >= from + text.length && text.indices.all { bytes[from + it] == text[it].code.toByte() }
            return when {
                at(1, "PNG") -> "image/png"
                at(0, "RIFF") && at(8, "WEBP") -> "image/webp"
                else -> "image/jpeg"
            }
        }
    }
}

/** [inner], with the cover handed to Windows through [covers] instead of its own address. */
internal class CoveredControls(
    private val inner: SystemMediaControls,
    private val covers: CoverServer,
) : SystemMediaControls {
    override fun update(info: MediaInfo) = inner.update(info.copy(thumbnailUrl = info.thumbnailUrl?.let(covers::address)))

    override fun close() {
        inner.close()
        covers.close()
    }
}

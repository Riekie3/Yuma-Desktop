/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.network

import app.yumadesktop.platform.Log
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import okhttp3.Call
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A small web server inside the app that fetches the song for the player through the app's own
 * network client. The player (mpv) cannot use a SOCKS proxy or DNS-over-HTTPS, nor an HTTP
 * proxy for secure addresses, so with those settings it plays from this relay instead.
 *
 * It answers only this computer, and only for addresses the app registered: each has a random
 * name that cannot be guessed.
 */
class StreamRelay(
    private val calls: Call.Factory,
) : AutoCloseable {
    private data class Target(
        val url: String,
        val headers: Map<String, String>,
    )

    /** The newest few songs; older names stop working. */
    private val targets =
        object : LinkedHashMap<String, Target>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Target>): Boolean = size > KEPT
        }
    private val random = SecureRandom()
    private val threads =
        Executors.newCachedThreadPool { task -> Thread(task, "stream-relay").apply { isDaemon = true } }
    private var server: HttpServer? = null

    /** An address on this computer that serves [url], asked for with [headers]. */
    @Synchronized
    fun register(
        url: String,
        headers: Map<String, String>,
    ): String {
        val running =
            server ?: HttpServer.create(InetSocketAddress(InetAddress.getByName(HOST), 0), 0).also {
                it.createContext("/") { exchange -> serve(exchange) }
                it.executor = threads
                it.start()
                server = it
            }
        val name = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        targets[name] = Target(url, headers)
        return "http://$HOST:${running.address.port}/$name"
    }

    @Synchronized
    private fun target(name: String): Target? = targets[name]

    private fun serve(exchange: HttpExchange) {
        try {
            val target = target(exchange.requestURI.path.removePrefix("/"))
            val method = exchange.requestMethod
            if (target == null || method !in setOf("GET", "HEAD")) {
                exchange.sendResponseHeaders(404, -1)
                return
            }
            val request =
                Request
                    .Builder()
                    .url(target.url)
                    .method(method, null)
                    .apply {
                        target.headers.forEach { (name, value) -> header(name, value) }
                        // Compressed answers would break seeking.
                        header("Accept-Encoding", "identity")
                        exchange.requestHeaders.getFirst("Range")?.let { header("Range", it) }
                    }.build()
            val call = calls.newCall(request)
            call.timeout().timeout(0, TimeUnit.SECONDS) // a song takes as long as it takes
            call.execute().use { response ->
                for (name in COPIED_HEADERS) response.header(name)?.let { exchange.responseHeaders.set(name, it) }
                val body = response.body
                val length = body?.contentLength() ?: -1
                when {
                    method == "HEAD" || body == null -> {
                        if (length >= 0) exchange.responseHeaders.set("Content-Length", length.toString())
                        exchange.sendResponseHeaders(response.code, -1)
                    }
                    else -> {
                        // 0 means "length not known" to this server, -1 "nothing to send".
                        exchange.sendResponseHeaders(response.code, if (length == 0L) -1 else maxOf(length, 0))
                        if (length != 0L) body.byteStream().copyTo(exchange.responseBody, BUFFER)
                    }
                }
            }
        } catch (error: IOException) {
            // The player closes the connection when it seeks or changes song; that lands here too.
            Log.i("relay", "Connection ended: ${error.javaClass.simpleName}")
            // Nothing sent yet: tell the player it failed. (Ignored when already sending.)
            runCatching { exchange.sendResponseHeaders(502, -1) }
        } catch (error: Exception) {
            Log.w("relay", "Could not relay: ${error.javaClass.simpleName}")
            runCatching { exchange.sendResponseHeaders(502, -1) }
        } finally {
            exchange.close()
        }
    }

    @Synchronized
    override fun close() {
        server?.stop(0)
        server = null
        threads.shutdownNow()
    }

    private companion object {
        const val HOST = "127.0.0.1"
        const val KEPT = 8
        const val BUFFER = 64 * 1024
        val COPIED_HEADERS = listOf("Content-Type", "Content-Range", "Accept-Ranges")
    }
}

/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from SharedLyricsEngine in
 * app/src/main/kotlin/moe/rukamori/archivetune/lyrics/LyricsHelper.kt @ 525b6cf
 */
package app.yumadesktop.lyrics

import app.yumadesktop.network.AppNetwork
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.betterlyrics.BetterLyrics
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * BetterLyrics (the module) has no connection of its own; this gives it one that follows the
 * proxy and DNS chosen in Settings. The other lyrics modules make their own: the ones on OkHttp
 * follow the proxy through Java's proxy chooser, LrcLib and SimpMusic do not (as on Android).
 */
class LyricsHttp(
    private val network: AppNetwork,
) : AutoCloseable {
    private var base: OkHttpClient? = null
    private var client: HttpClient? = null

    /** Call before asking; makes a new connection only after the network settings changed. */
    @Synchronized
    fun prepare() {
        val current = network.client
        if (current === base) return
        val created = create(current)
        BetterLyrics.setClient(created)
        client?.close()
        client = created
        base = current
    }

    private fun create(shared: OkHttpClient): HttpClient {
        // Its own threads and connections: closing this client must not close the app's.
        val okHttp =
            shared
                .newBuilder()
                .dispatcher(Dispatcher())
                .connectionPool(ConnectionPool())
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .build()
        return HttpClient(OkHttp) {
            engine { preconfigured = okHttp }
            install(ContentNegotiation) {
                json(
                    Json {
                        isLenient = true
                        ignoreUnknownKeys = true
                        explicitNulls = false
                        coerceInputValues = true
                    },
                )
            }
            install(HttpTimeout) {
                requestTimeoutMillis = 20_000
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 20_000
            }
            expectSuccess = false
        }
    }

    @Synchronized
    override fun close() {
        client?.close()
        client = null
        base = null
    }
}

/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/utils/resolver/PlaybackStreamValidator.kt @ 525b6cf
 */
package app.yumadesktop.stream

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

private val plainClient by lazy { OkHttpClient() }

/** Asks for the first two bytes of the stream with the player's headers. */
class OkHttpStreamProbe(
    /** The app's current network client (it changes with the proxy settings). */
    private val network: () -> OkHttpClient = { plainClient },
) : StreamProbe {
    override suspend fun check(
        url: String,
        headers: Map<String, String>,
    ): Int? =
        withContext(Dispatchers.IO) {
            val request =
                Request
                    .Builder()
                    .url(url)
                    .header("Range", "bytes=0-1")
                    .apply { headers.forEach { (name, value) -> header(name, value) } }
                    .build()
            val client =
                network()
                    .newBuilder()
                    .connectTimeout(4, TimeUnit.SECONDS)
                    .readTimeout(4, TimeUnit.SECONDS)
                    .callTimeout(6, TimeUnit.SECONDS)
                    .build()
            try {
                client.newCall(request).execute().use { response ->
                    val type = response.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
                    val notMedia = listOf("text/", "application/json", "application/xml").any { type.startsWith(it) }
                    when {
                        !response.isSuccessful -> response.code
                        notMedia -> 415
                        response.body?.source()?.request(1) != true -> 204
                        else -> response.code
                    }
                }
            } catch (_: IOException) {
                null
            }
        }
}

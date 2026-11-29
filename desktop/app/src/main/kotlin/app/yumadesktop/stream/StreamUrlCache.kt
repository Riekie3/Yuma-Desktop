/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/utils/StreamUrlCache.kt @ 525b6cf
 * (stream URL expiry and failed-client back-off; the PoToken cache comes with sign-in, Phase 4).
 */
package app.yumadesktop.stream

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap

/** Remembers resolved streams until shortly before their address expires. Thread-safe. */
class StreamUrlCache(
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val streams = ConcurrentHashMap<String, ResolvedStream>()
    private val blockedClients = ConcurrentHashMap<String, Long>()

    @Volatile
    var lastSuccessfulClientKey: String? = null

    /** A cached stream for [videoId] at [quality] with at least a minute left, or null. */
    fun get(
        videoId: String,
        quality: AudioQuality,
        authFingerprint: String,
    ): ResolvedStream? {
        val entry = streams[key(videoId, quality)] ?: return null
        return entry.takeIf { it.authFingerprint == authFingerprint && it.expiresAtMs > now() + EXPIRY_SAFETY_MS }
    }

    fun put(
        quality: AudioQuality,
        stream: ResolvedStream,
    ) {
        streams[key(stream.videoId, quality)] = stream
        // Keep the cache small: drop entries that have expired.
        if (streams.size > 200) streams.values.removeIf { it.expiresAtMs <= now() }
    }

    /** Forget [videoId], for example after its address stopped working. */
    fun invalidate(videoId: String) {
        streams.keys.removeIf { it.startsWith("$videoId|") }
    }

    /** When the address of the stream stops being valid: the earlier of what the API and the URL say. */
    fun expiresAtMs(
        apiExpiresInSeconds: Int?,
        url: String,
    ): Long {
        val fromApi = apiExpiresInSeconds?.takeIf { it > 0 }?.let { now() + it * 1000L }
        val fromUrl = url.toHttpUrlOrNull()?.queryParameter("expire")?.toLongOrNull()?.times(1000L)
        return listOfNotNull(fromApi, fromUrl).minOrNull() ?: (now() + DEFAULT_EXPIRE_SECONDS * 1000L)
    }

    /** After a 403/404/410/416 from a client's stream, skip that client for this song for 10 minutes. */
    fun markClientFailed(
        videoId: String,
        clientKey: String,
        httpStatus: Int?,
    ) {
        if (httpStatus !in setOf(403, 404, 410, 416)) return
        blockedClients["$videoId|$clientKey"] = now() + FAILED_CLIENT_BACKOFF_MS
    }

    fun isClientBlocked(
        videoId: String,
        clientKey: String,
    ): Boolean {
        val until = blockedClients["$videoId|$clientKey"] ?: return false
        if (until > now()) return true
        blockedClients.remove("$videoId|$clientKey")
        return false
    }

    fun clear() {
        streams.clear()
        blockedClients.clear()
        lastSuccessfulClientKey = null
    }

    private fun key(
        videoId: String,
        quality: AudioQuality,
    ) = "$videoId|$quality"

    companion object {
        const val EXPIRY_SAFETY_MS = 60_000L
        const val FAILED_CLIENT_BACKOFF_MS = 10 * 60 * 1000L
        const val DEFAULT_EXPIRE_SECONDS = 300
    }
}

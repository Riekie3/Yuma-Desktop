/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/sponsorblock/SponsorBlockRepository.kt @ 525b6cf
 * Desktop changes: plain OkHttp (so the app's proxy settings apply) instead of a Ktor client,
 * settings come from SettingsStore, and the User-Agent names this app.
 */
package app.yumadesktop.sponsorblock

import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.SponsorBlockApiUrlKey
import app.yumadesktop.settings.SponsorBlockCategoriesKey
import app.yumadesktop.settings.SponsorBlockEnabledKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal class SponsorBlockApiException(
    val statusCode: Int,
) : Exception("SponsorBlock request failed with HTTP $statusCode")

/** The saved SponsorBlock settings, with defaults for what was never changed. */
fun SettingsStore.sponsorBlockSettings(): Flow<SponsorBlockSettings> =
    data
        .map { preferences ->
            val stored = preferences[SponsorBlockCategoriesKey]
            SponsorBlockSettings(
                enabled = preferences[SponsorBlockEnabledKey] ?: SponsorBlockSettings.Default.enabled,
                categories =
                    stored?.mapNotNullTo(linkedSetOf(), SponsorBlockCategory::fromApiValue)
                        ?: SponsorBlockSettings.Default.categories,
                apiUrl =
                    normalizeSponsorBlockApiUrl(preferences[SponsorBlockApiUrlKey].orEmpty())
                        ?: DEFAULT_SPONSOR_BLOCK_API_URL,
            )
        }.distinctUntilChanged()

/**
 * Asks the SponsorBlock service which parts of a video others marked as skippable. Only the
 * first four characters of a hash of the video id are sent, so the service is not told which
 * video is playing.
 */
class SponsorBlockRepository(
    private val calls: Call.Factory,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

    private val responseCache =
        object : LinkedHashMap<RequestKey, List<SponsorBlockRawSegment>>(MAX_CACHE_ENTRIES + 1, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<RequestKey, List<SponsorBlockRawSegment>>): Boolean =
                size > MAX_CACHE_ENTRIES
        }

    internal suspend fun fetchSegments(
        videoId: String,
        categories: List<SponsorBlockCategory>,
        apiUrl: String,
    ): List<SponsorBlockRawSegment> {
        val categoryValues = categories.map(SponsorBlockCategory::apiValue)
        val key = RequestKey(apiUrl, videoId, categoryValues)
        cached(key)?.let { return it }

        val url =
            "$apiUrl/api/skipSegments/${hashPrefix(videoId)}"
                .toHttpUrl()
                .newBuilder()
                .addQueryParameter("categories", json.encodeToString(ListSerializer(String.serializer()), categoryValues))
                .addQueryParameter("actionTypes", SKIP_ACTION_TYPES_JSON)
                .addQueryParameter("service", YOUTUBE_SERVICE)
                .build()
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()

        // Interruptible: skipping to another song gives up on the old song's request.
        val segments =
            runInterruptible(Dispatchers.IO) {
                val call = calls.newCall(request)
                call.timeout().timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                call.execute().use { response ->
                    when {
                        response.code == 404 -> emptyList() // nothing marked for this video
                        !response.isSuccessful -> throw SponsorBlockApiException(response.code)
                        else ->
                            json
                                .decodeFromString(
                                    ListSerializer(SponsorBlockVideoResponse.serializer()),
                                    response.body?.string().orEmpty(),
                                ).firstOrNull { it.videoId == videoId }
                                ?.segments
                                .orEmpty()
                                .map { SponsorBlockRawSegment(it.segment, it.category, it.actionType) }
                    }
                }
            }
        remember(key, segments)
        return segments
    }

    @Synchronized
    private fun cached(key: RequestKey): List<SponsorBlockRawSegment>? = responseCache[key]

    @Synchronized
    private fun remember(
        key: RequestKey,
        segments: List<SponsorBlockRawSegment>,
    ) {
        responseCache[key] = segments
    }

    internal data class RequestKey(
        val apiUrl: String,
        val videoId: String,
        val categories: List<String>,
    )

    internal companion object {
        private const val REQUEST_TIMEOUT_SECONDS = 10L
        private const val MAX_CACHE_ENTRIES = 64
        private const val SKIP_ACTION_TYPES_JSON = "[\"skip\"]"
        private const val YOUTUBE_SERVICE = "YouTube"
        private const val USER_AGENT = "YumaDesktop"

        fun hashPrefix(videoId: String): String =
            MessageDigest
                .getInstance("SHA-256")
                .digest(videoId.toByteArray(Charsets.UTF_8))
                .take(2)
                .joinToString("") { "%02x".format(it) }
    }
}

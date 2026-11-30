/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/utils/YTPlayerUtils.kt,
 * the utils/resolver package (PlaybackFallbackLadderResolver, VisionOsFastPathResolver, PlaybackClientSelector,
 * PlaybackCandidateUrlResolver, PlaybackStreamUrlDecipher, PlaybackStreamValidator), utils/PlaybackErrorMapper.kt
 * and playback/resolvers/YtPlaybackResolver.kt @ 525b6cf.
 * Desktop changes: every lossless/FLAC path removed; no IP rotation; the chosen URL is probed
 * before it is returned; PoTokens (task 4.2) are made only right before a client that needs them.
 */
package app.yumadesktop.stream

import app.yumadesktop.platform.Log
import app.yumadesktop.potoken.PoTokenSource
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.innertube.PlaybackAuthState
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.YouTubeClient
import moe.rukamori.archivetune.innertube.models.response.PlayerResponse
import moe.rukamori.archivetune.innertube.pages.NewPipeUtils
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** A playable audio stream. [url] and [headers] go straight to the player; never log them. */
data class ResolvedStream(
    val videoId: String,
    val url: String,
    val headers: Map<String, String>,
    val itag: Int,
    val mimeType: String,
    val bitrate: Int,
    val durationMs: Long?,
    /** How much louder than YouTube's reference level the song is, for volume levelling. */
    val loudnessDb: Double?,
    val expiresAtMs: Long,
    val client: String,
    val authFingerprint: String,
) {
    override fun toString() = "ResolvedStream($videoId, itag=$itag, $mimeType, ${bitrate / 1000} kbps, client=$client)"
}

class StreamResolveException(
    val reason: Reason,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    enum class Reason {
        /** YouTube asked to prove the user is not a bot. */
        BOT_CHECK,

        /** Age-restricted or members-only: needs signing in (Phase 4). */
        SIGN_IN_REQUIRED,

        /** Removed, private or blocked in this country. */
        UNAVAILABLE,

        /** No internet, or YouTube did not answer. */
        NETWORK,

        /** YouTube answered, but no client gave a stream that works. */
        NO_STREAM,
    }
}

/** Checks that a stream answers before handing it to the player. Returns the HTTP status, or null when unreachable. */
fun interface StreamProbe {
    suspend fun check(
        url: String,
        headers: Map<String, String>,
    ): Int?
}

/**
 * Turns a YouTube video id into a playable audio stream: asks YouTube Music's player API as
 * several "clients" in turn (the same order as the Android app) until one gives a usable
 * audio format, deciphers it if needed, checks it answers, and caches it until it expires.
 */
class StreamResolver(
    private val session: YouTubeSession,
    cacheFolder: File,
    private val cache: StreamUrlCache = StreamUrlCache(),
    private val probe: StreamProbe = OkHttpStreamProbe(),
    private val poTokens: PoTokenSource? = null,
    /** Check runs only: which clients may be asked (all of them normally). */
    private val clientFilter: (YouTubeClient) -> Boolean = { true },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap<String, Deferred<ResolvedStream>>()

    init {
        CipherSetup.install(cacheFolder)
    }

    /** Throws [StreamResolveException]. Requests for the same song at the same time share one lookup. */
    suspend fun resolve(
        videoId: String,
        quality: AudioQuality = AudioQuality.AUTO,
        playlistId: String? = null,
    ): ResolvedStream {
        val key = "$videoId|$quality"
        // The lookup runs in the resolver's own scope, so one caller giving up (skipping the song)
        // doesn't cancel it for the others, and the result still lands in the cache.
        val running =
            inFlight.computeIfAbsent(key) {
                scope.async { resolveNow(videoId, quality, playlistId) }.also { job ->
                    job.invokeOnCompletion { inFlight.remove(key, job) }
                }
            }
        return running.await()
    }

    /** Forget a stream whose address stopped working (e.g. the player got HTTP 403). */
    fun invalidate(videoId: String) = cache.invalidate(videoId)

    /** Forget every stream, after the network settings changed. */
    fun clear() = cache.clear()

    private suspend fun resolveNow(
        videoId: String,
        quality: AudioQuality,
        playlistId: String?,
    ): ResolvedStream {
        val started = System.nanoTime()
        session.prepare()
        val auth = YouTube.currentPlaybackAuthState()
        cache.get(videoId, quality, auth.fingerprint)?.let { return it }

        val signedIn = auth.hasPlaybackLoginContext
        val clients =
            clientOrder(auth).filter { client ->
                when {
                    !clientFilter(client) -> false
                    client.loginRequired && !signedIn -> false
                    cache.isClientBlocked(videoId, StreamRequestHeaders.clientKey(client)) -> {
                        Log.i(TAG, "$videoId: skipping ${describe(client)} (failed recently)")
                        false
                    }
                    else -> true
                }
            }

        var signatureTimestamp: Int? = null
        var askedForSignatureTimestamp = false
        var answered = false
        var lastNetworkError: Throwable? = null
        val botClients = mutableListOf<String>()
        var signInReason: String? = null
        var unavailableReason: String? = null

        for (client in clients) {
            // The fast first client (visionOS) gives direct URLs; the others may need the player
            // script's signature timestamp, which costs a download, so fetch it only now.
            if (client != YouTubeClient.VISIONOS && !askedForSignatureTimestamp) {
                askedForSignatureTimestamp = true
                signatureTimestamp = signatureTimestamp(videoId)
            }
            // Only for the clients YouTube checks with them (web and TV), so the usual first
            // client never waits for the browser.
            val plan = poTokens?.planFor(videoId, client, auth)
            val requestAuth = plan?.let { tokenAuth(auth, it.tokens.playerToken, it.tokens.sessionToken, it.withoutCookie) } ?: auth
            val response =
                YouTube
                    .player(
                        videoId = videoId,
                        playlistId = playlistId,
                        client = client,
                        signatureTimestamp = signatureTimestamp,
                        poToken = plan?.tokens?.playerToken,
                        setLogin = signedIn && plan?.withoutCookie != true,
                        authState = requestAuth,
                    ).getOrElse { error ->
                        if (error is CancellationException) throw error
                        Log.w(TAG, "$videoId: ${describe(client)} request failed: ${error.message}")
                        if (error.isNetworkFailure()) lastNetworkError = error
                        null
                    } ?: continue
            answered = true
            val withTokens = if (plan != null) " (with PoToken${if (plan.withoutCookie) ", no cookie" else ""})" else ""

            val status = response.playabilityStatus
            if (status.status != "OK") {
                val reason = status.reason.orEmpty()
                Log.i(TAG, "$videoId: ${describe(client)}$withTokens says ${status.status}: $reason")
                when {
                    isBotCheck(reason) -> botClients += describe(client)
                    needsSignIn(status.status, reason) -> signInReason = reason.ifBlank { status.status }
                    else -> unavailableReason = reason.ifBlank { status.status }
                }
                continue
            }

            if (plan != null) Log.i(TAG, "$videoId: ${describe(client)}$withTokens says OK")
            val stream = pickStream(videoId, client, response, quality, requestAuth, auth) ?: continue
            cache.put(quality, stream)
            cache.lastSuccessfulClientKey = StreamRequestHeaders.clientKey(client)
            Log.i(TAG, "$videoId: $stream in ${(System.nanoTime() - started) / 1_000_000} ms")
            return stream
        }

        throw when {
            !answered && lastNetworkError != null ->
                StreamResolveException(StreamResolveException.Reason.NETWORK, "Could not reach YouTube", lastNetworkError)
            botClients.isNotEmpty() ->
                StreamResolveException(StreamResolveException.Reason.BOT_CHECK, "YouTube asked to confirm you're not a bot")
            signInReason != null ->
                StreamResolveException(StreamResolveException.Reason.SIGN_IN_REQUIRED, signInReason)
            unavailableReason != null ->
                StreamResolveException(StreamResolveException.Reason.UNAVAILABLE, unavailableReason)
            else -> StreamResolveException(StreamResolveException.Reason.NO_STREAM, "No playable audio stream found")
        }.also { Log.w(TAG, "$videoId: ${it.reason}: ${it.message}") }
    }

    /** The best working audio format from one client's answer, or null to try the next client. */
    private suspend fun pickStream(
        videoId: String,
        client: YouTubeClient,
        response: PlayerResponse,
        quality: AudioQuality,
        requestAuth: PlaybackAuthState,
        auth: PlaybackAuthState,
    ): ResolvedStream? {
        val durationMs =
            response.videoDetails
                ?.lengthSeconds
                ?.toLongOrNull()
                ?.takeIf { it > 0 }
                ?.times(1000)
        val candidates = StreamFormatSelector.candidates(response, quality)
        if (candidates.isEmpty()) {
            Log.i(TAG, "$videoId: ${describe(client)} has no audio formats")
            return null
        }
        for (format in candidates) {
            if (StreamFormatSelector.isLikelyPreview(format, durationMs)) continue
            val url =
                NewPipeUtils
                    .getStreamUrl(format, videoId, client, requestAuth) // adds the session token (pot=)
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        Log.i(TAG, "$videoId: ${describe(client)} itag ${format.itag} could not be deciphered: ${error.message}")
                    }.getOrNull()
                    ?.let { StreamRequestHeaders.patchClientVersion(it, client.clientVersion) }
                    ?: continue
            val headers = StreamRequestHeaders.forUrl(url)
            val httpStatus = probe.check(url, headers)
            if (httpStatus == null || httpStatus !in 200..299) {
                Log.w(TAG, "$videoId: ${describe(client)} itag ${format.itag} stream check gave ${httpStatus ?: "no answer"}")
                cache.markClientFailed(videoId, StreamRequestHeaders.clientKey(client), httpStatus)
                // Other formats from the same client usually fail the same way.
                return null
            }
            return ResolvedStream(
                videoId = videoId,
                url = url,
                headers = headers,
                itag = format.itag,
                mimeType = format.mimeType,
                bitrate = format.bitrate,
                durationMs = durationMs,
                loudnessDb = loudnessDb(format.loudnessDb, response.playerConfig?.audioConfig),
                expiresAtMs = cache.expiresAtMs(response.streamingData?.expiresInSeconds, url),
                client = describe(client),
                authFingerprint = auth.fingerprint,
            )
        }
        Log.i(TAG, "$videoId: ${describe(client)} gave no usable format out of ${candidates.size}")
        return null
    }

    private fun clientOrder(auth: PlaybackAuthState): List<YouTubeClient> {
        val lastSuccessful =
            cache.lastSuccessfulClientKey?.let { key ->
                FALLBACK_CLIENTS.firstOrNull { StreamRequestHeaders.clientKey(it) == key }
            }
        // Android's default stream client setting is ANDROID_VR, which means this when signed out.
        val preferred = if (auth.hasPlaybackLoginContext) YouTubeClient.ANDROID_MUSIC else YouTubeClient.ANDROID_VR_NO_AUTH
        val fallbacks =
            if (auth.hasPlaybackLoginContext) {
                FALLBACK_CLIENTS.filter { it.loginSupported } + FALLBACK_CLIENTS.filterNot { it.loginSupported }
            } else {
                FALLBACK_CLIENTS
            }
        return (listOfNotNull(YouTubeClient.VISIONOS, lastSuccessful, preferred) + fallbacks + YouTubeClient.WEB_REMIX).distinct()
    }

    private suspend fun signatureTimestamp(videoId: String): Int? =
        withTimeoutOrNull(SIGNATURE_TIMESTAMP_TIMEOUT_MS) {
            NewPipeUtils
                .getSignatureTimestamp(videoId)
                .onFailure { if (it is CancellationException) throw it else Log.w(TAG, "No signature timestamp: ${it.message}") }
                .getOrNull()
        }

    private fun describe(client: YouTubeClient) = "${client.clientName}@${client.clientVersion}"

    companion object {
        private const val TAG = "stream"
        private const val SIGNATURE_TIMESTAMP_TIMEOUT_MS = 10_000L

        /** YouTube's reference level: `perceptualLoudnessDb` is absolute, `loudnessDb` is compared with this. */
        private const val REFERENCE_LOUDNESS_DB = -14.0

        /**
         * The sign-in state for one request with tokens: the player token goes in the request,
         * the session token on the stream address. [withoutCookie] makes it a signed-out request.
         * Kept apart from the shared state, so cached streams stay keyed by the account alone.
         */
        internal fun tokenAuth(
            auth: PlaybackAuthState,
            playerToken: String,
            sessionToken: String,
            withoutCookie: Boolean,
        ): PlaybackAuthState {
            val base = if (withoutCookie) auth.copy(cookie = null, dataSyncId = null) else auth
            return base.copy(poTokenPlayer = playerToken, poTokenGvs = sessionToken, webClientPoTokenEnabled = true)
        }

        /**
         * The relative loudness from whichever field the client sent (visionOS only fills the
         * format's own field and the absolute one).
         */
        internal fun loudnessDb(
            formatLoudnessDb: Double?,
            audio: PlayerResponse.PlayerConfig.AudioConfig?,
        ): Double? =
            formatLoudnessDb
                ?: audio?.loudnessDb
                ?: audio?.perceptualLoudnessDb?.minus(REFERENCE_LOUDNESS_DB)

        /** Upstream's STREAM_FALLBACK_CLIENTS, same order. */
        val FALLBACK_CLIENTS: List<YouTubeClient> =
            listOf(
                YouTubeClient.IOS,
                YouTubeClient.MOBILE,
                YouTubeClient.ANDROID_MUSIC,
                YouTubeClient.IOS_MUSIC,
                YouTubeClient.ANDROID_VR_NO_AUTH,
                YouTubeClient.ANDROID_VR_1_61_48,
                YouTubeClient.ANDROID_VR_1_43_32,
                YouTubeClient.ANDROID_CREATOR,
                YouTubeClient.ANDROID_TESTSUITE,
                YouTubeClient.ANDROID_UNPLUGGED,
                YouTubeClient.IPADOS,
                YouTubeClient.VISIONOS,
                YouTubeClient.TVHTML5,
                YouTubeClient.TVHTML5_SIMPLY_EMBEDDED_PLAYER,
                YouTubeClient.WEB,
                YouTubeClient.WEB_CREATOR,
                YouTubeClient.WEB_REMIX,
            )

        /** Ported from PlaybackErrorMapper.isBotDetectionError. */
        internal fun isBotCheck(reason: String): Boolean {
            val lower = reason.lowercase(Locale.ROOT)
            return "bot" in lower || "unusual traffic" in lower || "automated" in lower ||
                ("confirm" in lower && "not a" in lower) || "not a robot" in lower ||
                ("verify" in lower && "human" in lower)
        }

        /** Ported from PlaybackErrorMapper.isLoginRecoveryError. */
        internal fun needsSignIn(
            status: String?,
            reason: String?,
        ): Boolean {
            val upper = status.orEmpty().uppercase(Locale.ROOT)
            val lower = reason.orEmpty().lowercase(Locale.ROOT)
            if (upper == "LOGIN_REQUIRED" || upper == "AGE_CHECK_REQUIRED" || upper == "AGE_VERIFICATION_REQUIRED") return true
            if (upper == "CONTENT_CHECK_REQUIRED") return true
            return listOf(
                "sign in", "confirm your age", "log in", "login", "age-restricted", "age restricted",
                "inappropriate for some users", "mature audiences", "adult",
            ).any { it in lower }
        }

        private fun Throwable.isNetworkFailure(): Boolean = generateSequence(this) { it.cause }.any { it is IOException }
    }
}

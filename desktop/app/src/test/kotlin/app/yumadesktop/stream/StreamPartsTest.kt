/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.stream

import moe.rukamori.archivetune.innertube.models.ResponseContext
import moe.rukamori.archivetune.innertube.models.YouTubeClient
import moe.rukamori.archivetune.innertube.models.response.PlayerResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Offline checks of the pieces of the stream resolver. */
class StreamPartsTest {
    private fun format(
        itag: Int,
        bitrate: Int,
        codec: String = "opus",
        direct: Boolean = true,
        approxMs: Long? = 200_000,
        video: Boolean = false,
    ) = StreamFormat(
        itag = itag,
        url = if (direct) "https://example.test/$itag" else null,
        mimeType = if (codec == "opus") "audio/webm; codecs=\"opus\"" else "audio/mp4; codecs=\"mp4a.40.2\"",
        bitrate = bitrate,
        width = if (video) 640 else null,
        height = if (video) 360 else null,
        contentLength = null,
        quality = "tiny",
        fps = null,
        qualityLabel = null,
        averageBitrate = null,
        audioQuality = null,
        approxDurationMs = approxMs?.toString(),
        audioSampleRate = 48_000,
        audioChannels = 2,
        loudnessDb = null,
        lastModified = null,
        signatureCipher = if (direct) null else "s=abc&url=https://example.test/$itag",
        cipher = null,
    )

    private fun response(vararg formats: StreamFormat) =
        PlayerResponse(
            responseContext = ResponseContext(visitorData = null, serviceTrackingParams = null),
            playabilityStatus = PlayerResponse.PlayabilityStatus("OK", null),
            playerConfig = null,
            streamingData = PlayerResponse.StreamingData(formats = null, adaptiveFormats = formats.toList(), expiresInSeconds = 21_540),
            videoDetails = null,
            playbackTracking = null,
        )

    // YouTube's usual audio set: Opus 251 (~150k), 250 (~70k), 249 (~55k); AAC 140 (~130k),
    // plus 774 (Opus ~256k, sometimes offered to Premium accounts) and a video format.
    private val usual =
        response(
            format(249, 55_000),
            format(250, 70_000),
            format(140, 130_000, "mp4a"),
            format(251, 150_000),
            format(774, 256_000),
            format(18, 500_000, video = true),
        )

    @Test
    fun qualityPicksTheRightBitrate() {
        assertEquals(listOf(774, 251, 140, 250, 249), StreamFormatSelector.candidates(usual, AudioQuality.HIGHEST).map { it.itag })
        assertEquals(774, StreamFormatSelector.candidates(usual, AudioQuality.AUTO).first().itag)
        // HIGH: the best stream at or below 160 kbps, then the smallest one above it.
        assertEquals(listOf(251, 140, 250, 249, 774), StreamFormatSelector.candidates(usual, AudioQuality.HIGH).map { it.itag })
        assertEquals(250, StreamFormatSelector.candidates(usual, AudioQuality.LOW).first().itag)
        // Metered AUTO behaves like HIGH; video formats are never offered.
        assertEquals(251, StreamFormatSelector.candidates(usual, AudioQuality.AUTO, metered = true).first().itag)
        assertTrue(StreamFormatSelector.candidates(usual, AudioQuality.HIGHEST).none { it.itag == 18 })
    }

    @Test
    fun directAddressesComeBeforeScrambledOnes() {
        val mixed = response(format(251, 150_000, direct = false), format(140, 130_000, "mp4a"))
        assertEquals(listOf(140, 251), StreamFormatSelector.candidates(mixed, AudioQuality.HIGHEST).map { it.itag })
        assertTrue(StreamFormatSelector.isCiphered(format(1, 1, direct = false)))
    }

    @Test
    fun previewsAreRecognised() {
        assertTrue(StreamFormatSelector.isLikelyPreview(format(251, 1, approxMs = 30_000), 240_000))
        assertFalse(StreamFormatSelector.isLikelyPreview(format(251, 1, approxMs = 239_000), 240_000))
        assertFalse("short songs are never previews", StreamFormatSelector.isLikelyPreview(format(251, 1, approxMs = 30_000), 60_000))
        assertEquals("opus", StreamFormatSelector.codecOf("audio/webm; codecs=\"opus\""))
    }

    @Test
    fun headersMatchTheClientInTheAddress() {
        val vision = StreamRequestHeaders.forUrl("https://rr1.googlevideo.com/videoplayback?c=VISIONOS&cver=0.1&expire=1")
        assertEquals(YouTubeClient.VISIONOS.userAgent, vision["User-Agent"])
        assertNull(vision["Origin"])

        val web = StreamRequestHeaders.forUrl("https://rr1.googlevideo.com/videoplayback?c=WEB_REMIX&cver=1.2")
        assertEquals(YouTubeClient.WEB_REMIX.userAgent, web["User-Agent"])
        assertEquals("https://music.youtube.com", web["Origin"])

        val tv = StreamRequestHeaders.forUrl("https://x.test/v?c=TVHTML5")
        assertEquals(YouTubeClient.REFERER_YOUTUBE_TV, tv["Referer"])

        assertEquals("https://x.test/v?c=IOS&cver=2.0&n=1", StreamRequestHeaders.patchClientVersion("https://x.test/v?c=IOS&cver=1.0&n=1", "2.0"))
    }

    private fun stream(
        id: String,
        expiresAtMs: Long,
        fingerprint: String = "anon",
    ) = ResolvedStream(id, "https://x.test/$id", emptyMap(), 251, "audio/webm", 150_000, 1, null, expiresAtMs, "VISIONOS@0.1", fingerprint)

    @Test
    fun cacheKeepsStreamsUntilAMinuteBeforeTheyExpire() {
        var now = 1_000_000L
        val cache = StreamUrlCache { now }
        val entry = stream("a", expiresAtMs = now + 10 * 60_000)
        cache.put(AudioQuality.AUTO, entry)
        assertSame(entry, cache.get("a", AudioQuality.AUTO, "anon"))
        assertNull("other quality", cache.get("a", AudioQuality.LOW, "anon"))
        assertNull("other account", cache.get("a", AudioQuality.AUTO, "signed-in"))
        now += 9 * 60_000 + 1
        assertNull("too close to expiry", cache.get("a", AudioQuality.AUTO, "anon"))

        cache.put(AudioQuality.AUTO, stream("b", expiresAtMs = now + 3_600_000))
        cache.invalidate("b")
        assertNull(cache.get("b", AudioQuality.AUTO, "anon"))
    }

    @Test
    fun expiryIsTheEarlierOfApiAndAddress() {
        val now = 1_000_000_000L
        val cache = StreamUrlCache { now }
        val urlExpire = (now / 1000) + 600 // 10 minutes
        assertEquals(urlExpire * 1000, cache.expiresAtMs(21_540, "https://x.test/v?expire=$urlExpire"))
        assertEquals(now + 300_000, cache.expiresAtMs(300, "https://x.test/v?expire=$urlExpire"))
        assertEquals(now + StreamUrlCache.DEFAULT_EXPIRE_SECONDS * 1000L, cache.expiresAtMs(null, "https://x.test/v"))
    }

    @Test
    fun failedClientsAreSkippedForTenMinutes() {
        var now = 0L
        val cache = StreamUrlCache { now }
        cache.markClientFailed("a", "IOS@1", 500) // not a stream refusal: ignored
        assertFalse(cache.isClientBlocked("a", "IOS@1"))
        cache.markClientFailed("a", "IOS@1", 403)
        assertTrue(cache.isClientBlocked("a", "IOS@1"))
        assertFalse("other song", cache.isClientBlocked("b", "IOS@1"))
        now += StreamUrlCache.FAILED_CLIENT_BACKOFF_MS + 1
        assertFalse(cache.isClientBlocked("a", "IOS@1"))
    }

    @Test
    fun refusalsAreClassified() {
        assertTrue(StreamResolver.isBotCheck("Sign in to confirm you’re not a bot"))
        assertFalse(StreamResolver.isBotCheck("This video is not available"))
        assertTrue(StreamResolver.needsSignIn("LOGIN_REQUIRED", "Please sign in"))
        assertTrue(StreamResolver.needsSignIn("UNPLAYABLE", "This video may be inappropriate for some users."))
        assertFalse(StreamResolver.needsSignIn("UNPLAYABLE", "This video is not available"))
        assertTrue("no Qobuz/Tidal/FLAC client", StreamResolver.FALLBACK_CLIENTS.none { "FLAC" in it.clientName || "QOBUZ" in it.clientName })
    }

    @Test
    fun streamTextHidesTheAddress() {
        assertFalse(stream("abc", 1).toString().contains("https://"))
    }
}

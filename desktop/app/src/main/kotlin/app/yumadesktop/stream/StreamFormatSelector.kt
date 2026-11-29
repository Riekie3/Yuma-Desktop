/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/utils/resolver/PlaybackFormatSelector.kt
 * and AudioQuality in constants/PreferenceKeys.kt @ 525b6cf.
 * Desktop changes: no Android network check (a PC is treated as unmetered), no pinned formats yet.
 */
package app.yumadesktop.stream

import androidx.datastore.preferences.core.stringPreferencesKey
import moe.rukamori.archivetune.innertube.models.response.PlayerResponse

/** Same names and stored values as Android. */
enum class AudioQuality {
    AUTO,
    HIGH,
    HIGHEST,
    LOW,
}

val AudioQualityKey = stringPreferencesKey("audioQuality")

typealias StreamFormat = PlayerResponse.StreamingData.Format

object StreamFormatSelector {
    /**
     * The audio-only formats worth trying, best first for [quality]. Direct (unciphered) URLs
     * come first because deciphering may be unavailable (DECISIONS.md 0.7).
     */
    fun candidates(
        response: PlayerResponse,
        quality: AudioQuality,
        metered: Boolean = false,
    ): List<StreamFormat> {
        val audio =
            response.streamingData
                ?.adaptiveFormats
                .orEmpty()
                .filter { it.isAudio && it.bitrate > 0 }
                .filter { it.url != null || it.signatureCipher != null || it.cipher != null }
        if (audio.isEmpty()) return emptyList()

        val effective =
            when (quality) {
                AudioQuality.AUTO -> if (metered) AudioQuality.HIGH else AudioQuality.HIGHEST
                else -> quality
            }
        val targetBitrate =
            when (effective) {
                AudioQuality.LOW -> 70_000
                AudioQuality.HIGH -> 160_000
                AudioQuality.HIGHEST, AudioQuality.AUTO -> null
            }

        val preferHigher =
            compareByDescending<StreamFormat> { it.url != null }
                .thenByDescending { it.bitrate }
                .thenByDescending { codecRank(codecOf(it.mimeType)) }
                .thenByDescending { it.audioSampleRate ?: 0 }
        val preferLowerAboveTarget =
            compareByDescending<StreamFormat> { it.url != null }
                .thenBy { it.bitrate }
                .thenByDescending { codecRank(codecOf(it.mimeType)) }
                .thenByDescending { it.audioSampleRate ?: 0 }

        if (targetBitrate == null) return audio.sortedWith(preferHigher)
        return audio.filter { it.bitrate <= targetBitrate }.sortedWith(preferHigher) +
            audio.filter { it.bitrate > targetBitrate }.sortedWith(preferLowerAboveTarget)
    }

    /** `audio/webm; codecs="opus"` → `opus`. */
    fun codecOf(mimeType: String): String? =
        Regex("""codecs="([^"]+)"""")
            .find(mimeType)
            ?.groupValues
            ?.getOrNull(1)
            ?.split(",")
            ?.firstOrNull()
            ?.trim()

    fun codecRank(codec: String?): Int =
        when {
            codec.isNullOrBlank() -> 0
            codec.contains("opus", ignoreCase = true) -> 3
            codec.contains("mp4a", ignoreCase = true) -> 2
            else -> 1
        }

    /** A 30-second preview offered instead of the full song (happens for some signed-in requests). */
    fun isLikelyPreview(
        format: StreamFormat,
        expectedDurationMs: Long?,
    ): Boolean {
        val approx = format.approxDurationMs?.toLongOrNull() ?: return false
        if (expectedDurationMs == null || expectedDurationMs < 90_000L) return false
        return approx in 1L..minOf(90_000L, expectedDurationMs * 9L / 10L)
    }

    fun isCiphered(format: StreamFormat): Boolean = format.url == null && (format.signatureCipher != null || format.cipher != null)
}

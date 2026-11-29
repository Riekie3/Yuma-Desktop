/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * The volume levelling limits are ported from app/src/main/kotlin/moe/rukamori/archivetune/
 * playback/audio/MusicServiceAudioMath.kt and AudioPolicyConstants.kt @ 525b6cf.
 * Desktop changes: both features are FFmpeg filters of the player, and levelling uses the
 * loudness compared with YouTube's reference level.
 */
package app.yumadesktop.player

import app.yumadesktop.settings.AudioNormalizationKey
import app.yumadesktop.settings.SkipSilenceKey
import androidx.datastore.preferences.core.Preferences
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10

/** The sound settings that become player filters. */
data class AudioOptions(
    /** Even out the volume between songs. */
    val normalize: Boolean = true,
    /** Play through quiet gaps without waiting. */
    val skipSilence: Boolean = false,
) {
    companion object {
        fun from(preferences: Preferences) =
            AudioOptions(
                normalize = preferences[AudioNormalizationKey] ?: AudioOptions().normalize,
                skipSilence = preferences[SkipSilenceKey] ?: AudioOptions().skipSilence,
            )
    }
}

private const val MIN_NORMALIZATION_FACTOR = 0.25f
private const val MAX_NORMALIZATION_FACTOR = 1.414f

/** Gaps quieter than -50 dB lasting over half a second are cut; the shown time stays true to the song. */
internal const val SKIP_SILENCE_FILTER =
    "silenceremove=stop_periods=-1:stop_duration=0.5:stop_threshold=-50dB:timestamp=copy"

/** The loudest a boosted song may peak, so that turning a quiet song up cannot distort it. */
private const val LIMITER_FILTER = "alimiter=limit=0.98:level=disabled"

/**
 * How much to turn a song up or down, in dB. [loudnessDb] says how much louder than YouTube's
 * reference level the song is. Between -12 dB and +3 dB, as on Android.
 */
internal fun normalizationGainDb(loudnessDb: Double?): Double {
    if (loudnessDb == null || !loudnessDb.isFinite()) return 0.0
    val min = 20 * log10(MIN_NORMALIZATION_FACTOR.toDouble())
    val max = 20 * log10(MAX_NORMALIZATION_FACTOR.toDouble())
    return (-loudnessDb).coerceIn(min, max)
}

/** The player filters for a song, in order. Silence is judged before the volume is changed. */
internal fun audioFilters(
    options: AudioOptions,
    loudnessDb: Double?,
): List<String> =
    buildList {
        if (options.skipSilence) add(SKIP_SILENCE_FILTER)
        val gain = if (options.normalize) normalizationGainDb(loudnessDb) else 0.0
        if (abs(gain) >= 0.1) {
            add("volume=" + String.format(Locale.ROOT, "%.2f", gain) + "dB")
            if (gain > 0) add(LIMITER_FILTER)
        }
    }

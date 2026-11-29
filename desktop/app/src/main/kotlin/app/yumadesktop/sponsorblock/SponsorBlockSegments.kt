/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/sponsorblock/SponsorBlockUseCases.kt @ 525b6cf
 * (GetSponsorBlockSegmentsUseCase).
 */
package app.yumadesktop.sponsorblock

import kotlin.math.max
import kotlin.math.roundToLong

private val youTubeVideoId = Regex("^[A-Za-z0-9_-]{11}$")
private const val SKIP_ACTION_TYPE = "skip"
private const val MIN_SEGMENT_DURATION_MS = 100L

/** The parts of [videoId] to jump over: only chosen categories, in order, overlaps joined. */
suspend fun SponsorBlockRepository.segmentsToSkip(
    videoId: String,
    settings: SponsorBlockSettings,
): List<SponsorBlockSegment> {
    if (!youTubeVideoId.matches(videoId) || !settings.enabled || settings.categories.isEmpty()) return emptyList()

    val ordered = SponsorBlockCategory.entries.filter(settings.categories::contains)
    val segments =
        fetchSegments(videoId, ordered, settings.apiUrl)
            .mapNotNull { it.toSegmentOrNull(settings.categories) }
            .sortedWith(compareBy(SponsorBlockSegment::startMs, SponsorBlockSegment::endMs))

    val merged = ArrayList<SponsorBlockSegment>(segments.size)
    for (segment in segments) {
        val previous = merged.lastOrNull()
        if (previous != null && segment.startMs <= previous.endMs) {
            merged[merged.lastIndex] = previous.copy(endMs = max(previous.endMs, segment.endMs))
        } else {
            merged += segment
        }
    }
    return merged
}

private fun SponsorBlockRawSegment.toSegmentOrNull(selected: Set<SponsorBlockCategory>): SponsorBlockSegment? {
    if (actionType != SKIP_ACTION_TYPE) return null
    val parsed = SponsorBlockCategory.fromApiValue(category) ?: return null
    if (parsed !in selected || segment.size < 2) return null

    val start = segment[0]
    val end = segment[1]
    if (!start.isFinite() || !end.isFinite() || start < 0.0 || end <= start) return null
    if (end > Long.MAX_VALUE / 1_000.0) return null

    val startMs = (start * 1_000).roundToLong().coerceAtLeast(0L)
    val endMs = (end * 1_000).roundToLong()
    if (endMs - startMs < MIN_SEGMENT_DURATION_MS) return null
    return SponsorBlockSegment(startMs, endMs)
}

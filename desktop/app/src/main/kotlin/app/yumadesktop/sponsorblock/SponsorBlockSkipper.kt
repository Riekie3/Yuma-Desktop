/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/sponsorblock/SponsorBlockPlaybackController.kt @ 525b6cf
 * Rewritten for the desktop PlayerController: it reacts to position updates instead of asking
 * the player five times a second, so nothing runs while paused.
 */
package app.yumadesktop.sponsorblock

import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.platform.Log
import app.yumadesktop.player.PlayerController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Watches the playing song and jumps over its marked parts. After the user moves in the song
 * themselves it waits [AFTER_USER_SEEK_MS] before skipping again. A failed lookup is only
 * logged: the song plays whole.
 */
class SponsorBlockSkipper(
    private val player: PlayerController,
    private val lookup: suspend (videoId: String, settings: SponsorBlockSettings) -> List<SponsorBlockSegment>,
    private val settings: Flow<SponsorBlockSettings>,
    private val notices: Notices? = null,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    /** The song whose marked parts are being watched for (read by tests). */
    @Volatile
    internal var watching: String? = null
        private set

    init {
        scope.launch {
            val song = player.queue.state.map { it.current?.track?.id }.distinctUntilChanged()
            // A new song or changed setting gives up on the previous one.
            combine(song, settings.distinctUntilChanged(), ::Pair).collectLatest { (videoId, chosen) ->
                watching = null
                if (videoId == null || !chosen.enabled) return@collectLatest
                // Counted before the lookup, so a move made while it runs is still waited for.
                val seeksBefore = player.userSeekCount
                val segments =
                    try {
                        lookup(videoId, chosen)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.w(TAG, "$videoId: no SponsorBlock data: ${error.message}")
                        emptyList()
                    }
                if (segments.isEmpty()) return@collectLatest
                Log.i(TAG, "$videoId: ${segments.size} part(s) to skip: ${segments.joinToString { it.describe() }}")
                val nonMusicOnly = chosen.categories == setOf(SponsorBlockCategory.MUSIC_OFF_TOPIC)
                watch(videoId, segments, seeksBefore, nonMusicOnly)
            }
        }
    }

    private suspend fun watch(
        videoId: String,
        segments: List<SponsorBlockSegment>,
        seeksBefore: Int,
        nonMusicOnly: Boolean,
    ) {
        var load = player.loadNumber
        var seeks = seeksBefore
        var skippedUpTo = -1L
        var waitUntil = 0L
        watching = videoId
        combine(player.positionMs, player.state) { position, _ -> position }.collect { position ->
            if (player.loadNumber != load) { // the song started again
                load = player.loadNumber
                skippedUpTo = -1
            }
            if (player.userSeekCount != seeks) {
                seeks = player.userSeekCount
                skippedUpTo = -1
                waitUntil = now() + AFTER_USER_SEEK_MS
            }
            if (now() < waitUntil) return@collect
            val segment =
                segments.firstOrNull { position >= it.startMs && position < it.endMs && it.endMs > skippedUpTo }
                    ?: return@collect
            if (player.skipPart(videoId, segment.startMs, segment.endMs)) {
                // Late position reports from before the jump must not skip the same part twice.
                skippedUpTo = segment.endMs
                Log.i(TAG, "$videoId: skipped ${segment.describe()} (was at ${position / 1000.0} s)")
                notices?.show(Notice.SkippedPart(nonMusicOnly))
            }
        }
    }

    private fun SponsorBlockSegment.describe() = "${startMs / 1000.0}-${endMs / 1000.0} s"

    override fun close() = scope.cancel()

    companion object {
        private const val TAG = "sponsorblock"
        const val AFTER_USER_SEEK_MS = 1_500L
    }
}

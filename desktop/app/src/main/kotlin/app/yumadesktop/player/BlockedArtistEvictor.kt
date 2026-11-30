/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */
// Ported from app/src/main/kotlin/moe/rukamori/archivetune/playback/queue/BlockedArtistEvictor.kt @ 525b6cf
package app.yumadesktop.player

import app.yumadesktop.library.ContentFilter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Takes the songs of blocked artists out of the queue, whenever either changes. */
class BlockedArtistEvictor(
    private val player: PlayerController,
    filters: Flow<ContentFilter>,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    init {
        val songs = player.queue.state.map { it.entries }.distinctUntilChanged()
        scope.launch { combine(filters, songs) { filter, _ -> filter }.collect(::evict) }
    }

    private fun evict(filter: ContentFilter) {
        if (filter.blockedArtistIds.isEmpty() && filter.blockedArtistNames.isEmpty()) return
        val queue = player.queue.state.value
        val blocked = queue.entries.filter { filter.blocksArtistOf(it.track) }
        val current = queue.current?.key
        // The playing song goes last, so the song that follows it is one that stays.
        for (entry in blocked.sortedBy { it.key == current }) player.remove(entry.key)
    }

    override fun close() = scope.cancel()
}

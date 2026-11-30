/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import kotlinx.serialization.Serializable

/** The queue as it is saved between runs. */
@Serializable
data class SavedQueue(
    /** In the order they will play. */
    val tracks: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val shuffled: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
    /** While shuffled: the normal order, as places in [tracks]. */
    val normalOrder: List<Int> = emptyList(),
    /** How far into the current song. */
    val positionMs: Long = 0,
) {
    /**
     * The queue with only the songs [keep] allows. The current song stays current; if it goes,
     * the next one that stays takes its place, from the start.
     */
    fun filtered(keep: (Track) -> Boolean): SavedQueue {
        val kept = tracks.indices.filter { keep(tracks[it]) }
        if (kept.size == tracks.size) return this
        val newPlace = kept.withIndex().associate { (new, old) -> old to new }
        val current = newPlace[currentIndex] ?: newPlace[kept.firstOrNull { it > currentIndex }] ?: kept.lastIndex
        return copy(
            tracks = kept.map { tracks[it] },
            currentIndex = current,
            normalOrder = normalOrder.mapNotNull { newPlace[it] },
            positionMs = if (currentIndex in newPlace) positionMs else 0,
        )
    }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlin.random.Random

/** Same three modes as Android. The repeat button steps through them in this order. */
@Serializable
enum class RepeatMode { OFF, ALL, ONE }

/** One place in the queue. [key] is unique, so the same song can be queued twice. */
data class QueueEntry(
    val key: Long,
    val track: Track,
)

/**
 * The queue as it will play: [entries] are in play order (already shuffled when [shuffled]).
 * Whenever the queue is not empty, [currentIndex] points at one of its entries.
 */
data class QueueState(
    val entries: List<QueueEntry> = emptyList(),
    val currentIndex: Int = -1,
    val shuffled: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
) {
    val current: QueueEntry? get() = entries.getOrNull(currentIndex)

    /** Whether the Next button has somewhere to go. Repeat-one counts as off here, as on Android. */
    val hasNext: Boolean get() = current != null && (currentIndex < entries.lastIndex || repeat == RepeatMode.ALL)

    val hasPrevious: Boolean get() = current != null && (currentIndex > 0 || repeat == RepeatMode.ALL)
}

/**
 * Keeps the play queue. Pure Kotlin: it only decides what is next; playing is the caller's job.
 * Safe to call from any thread, and every call returns at once.
 */
class QueueManager(
    private val random: Random = Random.Default,
) {
    private val mutableState = MutableStateFlow(QueueState())
    val state: StateFlow<QueueState> = mutableState.asStateFlow()

    /** While shuffled: the keys in their normal order, so turning shuffle off can put them back. */
    private var normalOrder: List<Long> = emptyList()
    private var lastKey = 0L

    /** Replaces the whole queue and starts at [startIndex]. Shuffle and repeat stay as they are. */
    @Synchronized
    fun setQueue(
        tracks: List<Track>,
        startIndex: Int = 0,
    ) {
        val old = mutableState.value
        val added = newEntries(tracks)
        if (added.isEmpty()) {
            clear()
            return
        }
        val start = startIndex.coerceIn(0, added.lastIndex)
        if (old.shuffled) {
            normalOrder = added.map { it.key }
            mutableState.value = old.copy(entries = currentFirst(added, added[start]), currentIndex = 0)
        } else {
            normalOrder = emptyList()
            mutableState.value = old.copy(entries = added, currentIndex = start)
        }
    }

    /** Adds songs to the end. In an empty queue the first of them becomes current. */
    @Synchronized
    fun add(tracks: List<Track>) {
        val old = mutableState.value
        val added = newEntries(tracks)
        if (added.isEmpty()) return
        if (old.shuffled) normalOrder = normalOrder + added.map { it.key }
        mutableState.value =
            old.copy(entries = old.entries + added, currentIndex = old.currentIndex.coerceAtLeast(0))
    }

    /** Inserts songs right after the current one. */
    @Synchronized
    fun playNext(tracks: List<Track>) {
        val old = mutableState.value
        val current = old.current ?: return add(tracks)
        val added = newEntries(tracks)
        if (added.isEmpty()) return
        if (old.shuffled) {
            val after = normalOrder.indexOf(current.key) + 1
            normalOrder = normalOrder.take(after) + added.map { it.key } + normalOrder.drop(after)
        }
        val at = old.currentIndex + 1
        mutableState.value = old.copy(entries = old.entries.take(at) + added + old.entries.drop(at))
    }

    /** "Play next" for a song already in the queue: moves it to right after the current one. */
    @Synchronized
    fun moveToNext(key: Long) {
        val old = mutableState.value
        val from = old.entries.indexOfFirst { it.key == key }
        if (from < 0 || from == old.currentIndex) return
        // Taking out a song that sits before the current one shifts the current one back.
        val to = if (from < old.currentIndex) old.currentIndex else old.currentIndex + 1
        move(from, to)
    }

    /** Moves the song at [from] so that it ends up at [to]. The current song stays current. */
    @Synchronized
    fun move(
        from: Int,
        to: Int,
    ) {
        val old = mutableState.value
        if (from !in old.entries.indices || to !in old.entries.indices || from == to) return
        val currentKey = old.current?.key
        val entries = old.entries.toMutableList().apply { add(to, removeAt(from)) }
        mutableState.value =
            old.copy(entries = entries, currentIndex = entries.indexOfFirst { it.key == currentKey })
    }

    /**
     * Takes a song out. When it was the current one, the following song becomes current and is
     * returned, so the caller can keep playing (with repeat-all, that may be the first song).
     * Returns null when nothing should start: the removed song was not current, or it was the
     * last one (then the new last song is current).
     */
    @Synchronized
    fun remove(key: Long): QueueEntry? {
        val old = mutableState.value
        val index = old.entries.indexOfFirst { it.key == key }
        if (index < 0) return null
        val entries = old.entries.filterNot { it.key == key }
        if (old.shuffled) normalOrder = normalOrder - key
        if (entries.isEmpty()) {
            mutableState.value = old.copy(entries = entries, currentIndex = -1)
            return null
        }
        if (index != old.currentIndex) {
            val current = if (index < old.currentIndex) old.currentIndex - 1 else old.currentIndex
            mutableState.value = old.copy(entries = entries, currentIndex = current)
            return null
        }
        val wraps = index > entries.lastIndex && old.repeat == RepeatMode.ALL
        val current = if (wraps) 0 else index.coerceAtMost(entries.lastIndex)
        mutableState.value = old.copy(entries = entries, currentIndex = current)
        return if (wraps || index <= entries.lastIndex) entries[current] else null
    }

    @Synchronized
    fun clear() {
        normalOrder = emptyList()
        mutableState.value = mutableState.value.copy(entries = emptyList(), currentIndex = -1)
    }

    /** The queue as it can be saved (the place in the song is added by the player). */
    @Synchronized
    fun save(): SavedQueue {
        val now = mutableState.value
        val place = now.entries.withIndex().associate { it.value.key to it.index }
        return SavedQueue(
            tracks = now.entries.map { it.track },
            currentIndex = now.currentIndex,
            shuffled = now.shuffled,
            repeat = now.repeat,
            normalOrder = if (now.shuffled) normalOrder.mapNotNull { place[it] } else emptyList(),
        )
    }

    /** Puts a saved queue back, with its shuffle and repeat settings. */
    @Synchronized
    fun restore(saved: SavedQueue) {
        val entries = newEntries(saved.tracks)
        val current = if (entries.isEmpty()) -1 else saved.currentIndex.coerceIn(0, entries.lastIndex)
        normalOrder =
            if (saved.shuffled) {
                val known = saved.normalOrder.mapNotNull { entries.getOrNull(it)?.key }.distinct()
                // A damaged list must not lose songs.
                known + entries.map { it.key }.filterNot { it in known }
            } else {
                emptyList()
            }
        mutableState.value = QueueState(entries, current, saved.shuffled, saved.repeat)
    }

    /** Jumps to a song already in the queue. */
    @Synchronized
    fun select(key: Long): QueueEntry? {
        val index = mutableState.value.entries.indexOfFirst { it.key == key }
        return if (index < 0) null else goTo(index)
    }

    /**
     * The Next button. Returns null at the end of the queue (unless repeat-all wraps around).
     * Songs [skip] says yes to are passed over.
     */
    @Synchronized
    fun next(skip: (Track) -> Boolean = { false }): QueueEntry? = indexAfter(1, skip)?.let(::goTo)

    /** The Previous button. Returns null at the start of the queue (unless repeat-all wraps around). */
    @Synchronized
    fun previous(skip: (Track) -> Boolean = { false }): QueueEntry? = indexAfter(-1, skip)?.let(::goTo)

    /** What [next] would move to, without moving. */
    @Synchronized
    fun peekNext(skip: (Track) -> Boolean = { false }): QueueEntry? =
        indexAfter(1, skip)?.let { mutableState.value.entries[it] }

    /** What to play after a song finished on its own: the same one again with repeat-one. */
    @Synchronized
    fun onTrackEnded(skip: (Track) -> Boolean = { false }): QueueEntry? {
        val old = mutableState.value
        val current = old.current
        return if (old.repeat == RepeatMode.ONE && (current == null || !skip(current.track))) current else next(skip)
    }

    /** The nearest song in [step]'s direction that is not skipped. Must be called holding this. */
    private fun indexAfter(
        step: Int,
        skip: (Track) -> Boolean,
    ): Int? {
        val old = mutableState.value
        if (old.current == null) return null
        var index = old.currentIndex
        repeat(old.entries.size) {
            index += step
            if (index !in old.entries.indices) {
                if (old.repeat != RepeatMode.ALL) return null
                index = if (step > 0) 0 else old.entries.lastIndex
            }
            if (!skip(old.entries[index].track)) return index
        }
        return null
    }

    /**
     * Turning shuffle on keeps the current song playing, puts it first and shuffles everything
     * else after it. Turning it off restores the normal order around the current song.
     */
    @Synchronized
    fun setShuffle(enabled: Boolean) {
        val old = mutableState.value
        if (old.shuffled == enabled) return
        val current = old.current
        if (current == null) {
            normalOrder = emptyList()
            mutableState.value = old.copy(shuffled = enabled)
            return
        }
        if (enabled) {
            normalOrder = old.entries.map { it.key }
            mutableState.value =
                old.copy(entries = currentFirst(old.entries, current), currentIndex = 0, shuffled = true)
        } else {
            val byKey = old.entries.associateBy { it.key }
            val entries = normalOrder.mapNotNull { byKey[it] }
            normalOrder = emptyList()
            mutableState.value =
                old.copy(entries = entries, currentIndex = entries.indexOf(current), shuffled = false)
        }
    }

    @Synchronized
    fun toggleShuffle() = setShuffle(!mutableState.value.shuffled)

    @Synchronized
    fun setRepeat(mode: RepeatMode) {
        mutableState.value = mutableState.value.copy(repeat = mode)
    }

    /** Off, then all, then one, then off again. */
    @Synchronized
    fun cycleRepeat() = setRepeat(RepeatMode.entries[(mutableState.value.repeat.ordinal + 1) % RepeatMode.entries.size])

    private fun goTo(index: Int): QueueEntry {
        val next = mutableState.value.copy(currentIndex = index)
        mutableState.value = next
        return next.entries[index]
    }

    private fun newEntries(tracks: List<Track>) = tracks.map { QueueEntry(++lastKey, it) }

    private fun currentFirst(
        entries: List<QueueEntry>,
        current: QueueEntry,
    ) = listOf(current) + (entries - current).shuffled(random)
}

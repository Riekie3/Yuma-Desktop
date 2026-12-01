/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/utils/SyncState.kt @ 525b6cf
 * (markYtmLikeMutated, hasRecentYtmLikeMutation).
 */
package app.yumadesktop.sync

import java.util.concurrent.ConcurrentHashMap

/**
 * Songs whose like was changed here a moment ago. YouTube takes a while to list the change,
 * so for [cooldownMs] a sync leaves these songs' likes as they are.
 */
class RecentLikes(
    private val cooldownMs: Long = 120_000L,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val changed = ConcurrentHashMap<String, Long>()

    fun mark(songId: String) {
        changed[songId] = now()
    }

    operator fun contains(songId: String): Boolean {
        val at = changed[songId] ?: return false
        if (now() - at < cooldownMs) return true
        changed.remove(songId, at)
        return false
    }
}

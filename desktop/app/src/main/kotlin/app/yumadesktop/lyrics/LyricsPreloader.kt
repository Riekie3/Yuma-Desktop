/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/lyrics/LyricsPreloadManager.kt @ 525b6cf
 */
package app.yumadesktop.lyrics

import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.settings.DefaultQueueLyricsPreloadCount
import app.yumadesktop.settings.LowDataModeKey
import app.yumadesktop.settings.MaxQueueLyricsPreloadCount
import app.yumadesktop.settings.PreloadQueueLyricsEnabledKey
import app.yumadesktop.settings.QueueLyricsPreloadCountKey
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch

/**
 * Gets the lyrics of the next songs in the queue ready, so that they show at once (task 6.3).
 * One song after the other; a new song or a changed queue starts over with what is next then.
 *
 * Nothing is asked before music has played once (the queue brought back at the start of the app
 * stays quiet), nor in low data mode.
 */
class LyricsPreloader(
    player: PlayerController,
    settings: SettingsStore,
    controller: LyricsController,
    /** The queue has to stay as it is this long: skipping through songs asks about none of them. */
    settleMillis: Long = 1_500,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : AutoCloseable {
    init {
        val hasPlayed =
            player.state
                .map { it.status == PlaybackStatus.PLAYING }
                .runningFold(false) { before, playing -> before || playing }
        val wanted =
            settings.data.map {
                val off = it[PreloadQueueLyricsEnabledKey] == false || it[LowDataModeKey] == true
                if (off) 0 else (it[QueueLyricsPreloadCountKey] ?: DefaultQueueLyricsPreloadCount).coerceIn(0, MaxQueueLyricsPreloadCount)
            }
        scope.launch {
            combine(hasPlayed, wanted, player.queue.state) { played, count, queue ->
                if (!played || queue.current == null) {
                    emptyList()
                } else {
                    queue.entries.drop(queue.currentIndex + 1).take(count).map { it.track }
                }
            }.distinctUntilChanged { old, new -> old.map(Track::id) == new.map(Track::id) }
                .collectLatest { next ->
                    if (next.isEmpty()) return@collectLatest
                    delay(settleMillis)
                    next.forEach { controller.preload(it) }
                }
        }
    }

    override fun close() {
        scope.cancel()
    }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop

import app.yumadesktop.platform.Log
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.toTrack
import app.yumadesktop.search.SearchController
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.innertube.models.SongItem

private const val SETTLE_MS = 20_000L
private const val SKIPS = 15
private const val SKIP_EVERY_MS = 8_000L

/**
 * `-Dyuma.perfRun=<search>` walks the app through the states measured by
 * `desktop/tools/measure.ps1` (task 2.14), logs where each one begins and ends, and returns.
 * Silent (volume 0). Use it with `-Dyuma.dataDir`, as the volume and search history are saved.
 * `-Dyuma.perfSeconds` is how long each state is held (default 60). With `-Dyuma.perfShort`
 * only the state after the skips is measured.
 */
suspend fun perfRun(
    query: String,
    navigator: Navigator,
    search: SearchController,
    player: PlayerController,
    setMinimised: (Boolean) -> Unit,
) {
    val holdMs = (System.getProperty("yuma.perfSeconds")?.toLongOrNull() ?: 60) * 1000
    // A shorter walk, to compare settings: search, play, skip, and the state after that.
    val short = System.getProperty("yuma.perfShort") != null

    suspend fun measure(name: String) {
        delay(SETTLE_MS)
        Log.i("app", "Perf: $name begin")
        delay(holdMs)
        Log.i("app", "Perf: $name end (${player.state.value.status} at ${player.positionMs.value / 1000} s)")
    }

    player.setVolume(0f)
    if (!short) measure("start-page")

    navigator.navigate(Screen.Search)
    search.submit(query)
    val page = withTimeoutOrNull(30_000) { search.state.first { it.current.page != null }.current.page }
    val songs = page?.items?.filterIsInstance<SongItem>().orEmpty()
    if (songs.isEmpty()) {
        Log.w("app", "Perf: nothing found for '$query', stopping")
        return
    }
    if (!short) measure("search-results")

    player.play(songs.map { it.toTrack() }, 0)
    if (!short) {
        measure("playing-visible")
        setMinimised(true)
        measure("playing-minimised")
        setMinimised(false)
    }

    Log.i("app", "Perf: skipping begin")
    repeat(SKIPS) {
        player.next()
        delay(SKIP_EVERY_MS)
    }
    Log.i("app", "Perf: skipping end (${player.state.value.status} at ${player.positionMs.value / 1000} s)")
    measure("playing-after-skips")
    if (short) {
        Log.i("app", "Perf: done")
        return
    }

    player.pause()
    measure("paused-visible")
    setMinimised(true)
    measure("paused-minimised")
    Log.i("app", "Perf: done")
}

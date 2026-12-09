/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop

import app.yumadesktop.download.DownloadEngine
import app.yumadesktop.download.DownloadStatus
import app.yumadesktop.download.DownloadStore
import app.yumadesktop.download.SavedCovers
import app.yumadesktop.library.Library
import app.yumadesktop.platform.Log
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.player.toTrack
import app.yumadesktop.settings.LibraryTabKey
import app.yumadesktop.ui.library.LibraryTab
import app.yumadesktop.ui.settings.SettingsPage
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.shell.ShellState
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter
import moe.rukamori.archivetune.innertube.models.SongItem
import org.jetbrains.skiko.SkiaLayer
import java.awt.Component
import java.awt.Container
import java.io.File

private const val SONGS = 50
private const val CLOSE_AT = 22
private const val CRASH_AT = 36
private const val LONGEST_SECONDS = 420
private const val QUIET_MS = 15_000L
private const val HOLD_MS = 45_000L
private const val QUEUE_WAIT_MS = 4 * 60_000L
private const val TAG = "app"

/** What one run of [perfDownloads] needs from the app. */
class DownloadCheck(
    val window: Container,
    val navigator: Navigator,
    val shell: ShellState,
    val player: PlayerController,
    val library: Library,
    val youTube: YouTubeSession,
    val engine: DownloadEngine,
    val store: DownloadStore,
    val covers: SavedCovers,
)

/**
 * The download check of task 9.9, in the real window, silent. `-Dyuma.perfDownloads=<stage>`
 * with the same `-Dyuma.dataDir` each time, and `-Dyuma.perfOut=<folder>` for the frame times:
 *
 * 1. `begin` plays a song, queues [SONGS] others, scrolls the list while they arrive and, part
 *    of the way through, returns so the window closes normally.
 * 2. `crash` carries on and stops the program dead part of the way, as a crash would.
 * 3. `finish` carries on to the end, checks every file, then measures playing and idle.
 *
 * `still` (on an empty data folder) scrolls the same long queue with downloading paused, to
 * tell what the list costs from what fetching costs.
 *
 * `desktop/tools/measure.ps1 -Mode downloads` runs the three and samples memory and processor.
 */
suspend fun perfDownloads(
    stage: String,
    out: File,
    check: DownloadCheck,
) = with(check) {
    out.mkdirs()
    val wheel = find(window) { it.mouseWheelListeners.isNotEmpty() }
    val layer = find(window) { it is SkiaLayer } as SkiaLayer?
    if (wheel == null || layer == null) return@with Log.w(TAG, "Perf: no component takes the wheel")

    // Songs found fresh each time: the ones played are never among the ones downloaded.
    val found = findSongs(youTube, SONGS + 30)
    val wanted = found.take(SONGS)
    val downloaded = store.downloadedIds.first()
    val waiting = store.queued().map { it.id }.toSet()
    val toPlay = found.drop(SONGS).filter { it.id !in downloaded && it.id !in waiting }
    if (toPlay.isEmpty() || (stage == "begin" && wanted.size < SONGS)) {
        return@with Log.w(TAG, "Perf: only ${found.size} songs found, stopping")
    }
    player.setVolume(0f)
    player.play(toPlay, 0)
    library.settings.set(LibraryTabKey, LibraryTab.DOWNLOADED.name)
    navigator.navigate(Screen.Library)
    withTimeoutOrNull(60_000) { player.state.first { it.status == PlaybackStatus.PLAYING } }
        ?: return@with Log.w(TAG, "Perf: the song did not start (${player.state.value})")

    suspend fun downloadedCount() = store.downloadedIds.first().size

    suspend fun hold(name: String) {
        delay(QUIET_MS)
        Log.i(TAG, "Perf: $name begin")
        watching(player, name) { delay(HOLD_MS) }
        Log.i(TAG, "Perf: $name end (${player.state.value.status})")
    }

    /** Scrolls the list until [enough] downloads are done or nothing is left to fetch. */
    suspend fun download(
        name: String,
        enough: Int,
        start: () -> Unit,
    ) {
        var count = downloadedCount()
        coroutineScope {
            val counting = launch { store.downloadedIds.collect { count = it.size } }
            Log.i(TAG, "Perf: $name begin")
            val began = System.currentTimeMillis()
            val before = count
            start()
            watching(player, name) {
                delay(500) // the new songs reach the list
                scrollThrough(name, out, wheel, layer, steps = 20, legs = 400) {
                    val state = engine.state.value
                    count >= enough || state.stopped != null ||
                        state.items.none { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.RUNNING }
                }
            }
            val state = engine.state.value
            Log.i(
                TAG,
                "Perf: $name end: ${count - before} songs in ${(System.currentTimeMillis() - began) / 1000} s, " +
                    "$count downloaded, ${state.items.size} in the queue, " +
                    "${state.items.count { it.status == DownloadStatus.FAILED }} failed, stopped: ${state.stopped}",
            )
            counting.cancel()
        }
    }

    when (stage) {
        "begin" -> {
            hold("playing-before")
            download("downloading-1", CLOSE_AT) { engine.download(wanted) }
            Log.i(TAG, "Perf: closing the window in the middle")
        }
        "crash" -> {
            download("downloading-2", CRASH_AT) {}
            Log.i(TAG, "Perf: stopping the program dead, ${engine.state.value.items.size} songs still queued")
            Log.flush()
            Runtime.getRuntime().halt(3)
        }
        // For comparison: the same list of waiting songs, with nothing being fetched.
        "still" -> {
            engine.pauseAll()
            engine.download(wanted).join()
            delay(QUIET_MS)
            Log.i(TAG, "Perf: still begin")
            watching(player, "still") { scrollThrough("still", out, wheel, layer, steps = 20, legs = 90) }
            Log.i(TAG, "Perf: still end: ${engine.state.value.items.size} in the queue, stopped: ${engine.state.value.stopped}")
        }
        "finish" -> {
            download("downloading-3", Int.MAX_VALUE) {}
            // Covers and lyrics follow the sound, one song at a time.
            val extras =
                withTimeoutOrNull(QUEUE_WAIT_MS) {
                    for (id in store.downloadedIds.first()) {
                        while (library.database.getLyricsById(id) == null) delay(500)
                    }
                }
            verify(check, complete = extras != null)
            hold("playing-after")
            scrollThrough("list-after", out, wheel, layer, steps = 20, legs = 6)
            windowPictures(check, out, layer)
            player.pause()
            hold("idle-after-queue")
        }
    }
    Log.i(TAG, "Perf: done")
}

/**
 * Pictures of the real window where downloads show, so that a missing button is seen: screen
 * tests build their own screens and cannot notice what the window leaves out.
 */
private suspend fun windowPictures(
    check: DownloadCheck,
    out: File,
    layer: SkiaLayer,
) = with(check) {
    suspend fun take(name: String) {
        delay(3_000)
        picture(layer, File(out, "window-$name.png"))
    }
    take("downloaded")
    shell.wantedSettingsPage = SettingsPage.STORAGE
    navigator.navigate(Screen.Settings)
    take("settings")
    library.settings.set(LibraryTabKey, LibraryTab.SONGS.name)
    navigator.navigate(Screen.Library)
    take("songs")
    shell.openPlayer()
    take("player")
    shell.closePlayer()
}

/** Songs of ordinary length, from a few searches. */
private suspend fun findSongs(
    youTube: YouTubeSession,
    count: Int,
): List<Track> =
    withContext(Dispatchers.IO) {
        youTube.prepare()
        val songs = LinkedHashMap<String, Track>()
        for (words in listOf("pop hits", "acoustic", "jazz piano", "indie rock")) {
            var result = YouTube.search(words, SearchFilter.FILTER_SONG).getOrNull() ?: continue
            for (page in 1..3) {
                result.items
                    .filterIsInstance<SongItem>()
                    .filter { (it.duration ?: Int.MAX_VALUE) <= LONGEST_SECONDS }
                    .forEach { songs.getOrPut(it.id) { it.toTrack() } }
                if (songs.size >= count) break
                val next = result.continuation ?: break
                result = YouTube.searchContinuation(next).getOrNull() ?: break
            }
            if (songs.size >= count) break
        }
        songs.values.take(count)
    }

/** Runs [block] while noting how far the song moved and whether it ever stopped to wait. */
private suspend fun watching(
    player: PlayerController,
    name: String,
    block: suspend CoroutineScope.() -> Unit,
) = coroutineScope {
    var checks = 0
    var notPlaying = 0
    var advancedMs = 0L
    val began = System.currentTimeMillis()
    val watcher =
        launch {
            var play = player.state.value.playNumber
            var position = player.positionMs.value
            while (isActive) {
                delay(500)
                val state = player.state.value
                val now = player.positionMs.value
                checks++
                if (state.status != PlaybackStatus.PLAYING) notPlaying++
                if (state.playNumber == play && now > position) advancedMs += now - position
                play = state.playNumber
                position = now
            }
        }
    block()
    watcher.cancel()
    Log.i(
        TAG,
        "Perf: $name playback: ${advancedMs / 1000} s of sound in ${(System.currentTimeMillis() - began) / 1000} s, " +
            "not playing in $notPlaying of $checks checks",
    )
}

/** Every downloaded file is whole and has its cover and lyrics; nothing half-made is left. */
private suspend fun verify(
    check: DownloadCheck,
    complete: Boolean,
) = withContext(Dispatchers.IO) {
    val ids = check.store.downloadedIds.first()
    var whole = 0
    var covers = 0
    var lyrics = 0
    for (id in ids) {
        if (check.store.offlineCopy(id) != null) whole++
        val url = check.library.database.getSongById(id)?.song?.thumbnailUrl
        if (url != null && check.covers.fileFor(url) != null) covers++
        if (check.library.database.getLyricsById(id) != null) lyrics++
    }
    val names = check.store.folder.list().orEmpty()
    Log.i(
        TAG,
        "Perf: check: ${ids.size} downloaded, $whole whole, $covers with a cover, $lyrics with a lyrics answer" +
            "${if (complete) "" else " (gave up waiting)"}, ${names.count { it.endsWith(".part") }} half files, " +
            "queue file ${if ("queue.json" in names) "left over" else "gone"}, " +
            "${check.store.usedBytes() / 1_048_576} MB on disk",
    )
}

private fun find(
    component: Component,
    matches: (Component) -> Boolean,
): Component? {
    val inside = (component as? Container)?.components?.firstNotNullOfOrNull { find(it, matches) }
    return inside ?: component.takeIf(matches)
}

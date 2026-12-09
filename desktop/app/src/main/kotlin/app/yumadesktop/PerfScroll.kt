/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop

import androidx.compose.runtime.withFrameNanos
import app.yumadesktop.library.Library
import app.yumadesktop.online.HomeController
import app.yumadesktop.platform.Log
import app.yumadesktop.player.Track
import app.yumadesktop.player.toTrack
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skiko.SkiaLayer
import java.awt.Component
import java.awt.Container
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.io.File
import javax.swing.SwingUtilities

private const val PLAYLIST_NAME = "Scroll check"
private const val PLAYLIST_SIZE = 500
private const val WHEEL_EVERY_MS = 50L

/** A 60 fps picture is due every 16.7 ms; a little more allows for the clock's own jitter. */
private const val SLOW_FRAME_MS = 17.5
private const val VERY_SLOW_FRAME_MS = 33.4

/**
 * `-Dyuma.perfScroll=<folder>` turns the mouse wheel over the real window, first on Home and
 * then on a 500-song playlist (made once from searches), and logs how long the frames took
 * (task 5.16). Each is done twice: the first pass builds the rows and reads their pictures, the
 * second finds them kept. The frame times are also saved to `<folder>/frames-<name>.csv`, with
 * pictures of the window before and after the first leg, which show that it moved. Use it with
 * `-Dyuma.dataDir`.
 */
suspend fun perfScroll(
    folder: File,
    window: Container,
    navigator: Navigator,
    home: HomeController,
    library: Library,
) {
    folder.mkdirs()
    val wheel = find(window) { it.mouseWheelListeners.isNotEmpty() }
    val layer = find(window) { it is SkiaLayer } as SkiaLayer?
    if (wheel == null || layer == null) return Log.w("perf", "Scroll: no component takes the wheel")
    Log.i("perf", "Scroll: drawing with ${layer.renderApi}, window ${window.width}x${window.height}")

    delay(2_000)
    navigator.navigate(Screen.Home)
    val loaded = withTimeoutOrNull(30_000) { home.feed.first { !it.loading && it.sections.isNotEmpty() } }
    if (loaded == null) Log.w("perf", "Scroll: Home did not load; it is scrolled as it is")
    delay(5_000)
    // Home is short, so it is scrolled down and back several times to keep it moving.
    scrollThrough("home-first", folder, wheel, layer, steps = 40, legs = 6)
    delay(3_000)
    scrollThrough("home-again", folder, wheel, layer, steps = 40, legs = 6)

    val playlist = scrollPlaylist(library) ?: return Log.w("perf", "Scroll: no playlist to scroll")
    navigator.navigate(Screen.Playlist(playlist, PLAYLIST_NAME))
    delay(5_000)
    // One notch at a time, so that 200 turns stay well inside the 500 songs.
    scrollThrough("playlist-first", folder, wheel, layer, steps = 200, legs = 2)
    delay(3_000)
    scrollThrough("playlist-again", folder, wheel, layer, steps = 200, legs = 2)
    Log.i("perf", "Scroll: done")
}

/**
 * [legs] stretches of [steps] wheel turns (fewer once [enough] says so), down and up by turns,
 * while every frame's time is noted. The pictures are taken between stretches, so taking them is not counted.
 */
internal suspend fun scrollThrough(
    name: String,
    folder: File,
    wheel: Component,
    layer: SkiaLayer,
    steps: Int,
    legs: Int,
    enough: () -> Boolean = { false },
) {
    picture(layer, File(folder, "$name-start.png"))
    val gaps = ArrayList<Double>(steps * legs * 20)
    for (leg in 0 until legs) {
        val direction = if (leg % 2 == 0) 1 else -1
        val times = ArrayList<Long>(steps * 20)
        coroutineScope {
            val frames: Job =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    while (isActive) withFrameNanos { times.add(it) }
                }
            repeat(steps) {
                turn(wheel, direction)
                delay(WHEEL_EVERY_MS)
            }
            frames.cancel()
        }
        times.zipWithNext { a, b -> gaps.add((b - a) / 1_000_000.0) }
        if (leg == 0) picture(layer, File(folder, "$name-down.png"))
        if (enough()) break
    }
    File(folder, "frames-$name.csv").writeText("ms\n" + gaps.joinToString("\n") { "%.3f".format(java.util.Locale.ROOT, it) })
    if (gaps.isEmpty()) return Log.w("perf", "Scroll $name: no frames")
    val sorted = gaps.sorted()

    fun at(share: Double) = sorted[((sorted.size - 1) * share).toInt()]
    val total = gaps.sum()
    val slow = gaps.filter { it > SLOW_FRAME_MS }
    Log.i(
        "perf",
        ("Scroll %s: %.1f s, %d frames, %.0f fps, frame ms median %.1f, p95 %.1f, p99 %.1f, worst %.0f; " +
            "over %.1f ms: %d (%.1f%% of the time), over %.1f ms: %d").format(
            java.util.Locale.ROOT,
            name,
            total / 1000,
            gaps.size,
            gaps.size / (total / 1000),
            at(0.5),
            at(0.95),
            at(0.99),
            sorted.last(),
            SLOW_FRAME_MS,
            slow.size,
            slow.sum() / total * 100,
            VERY_SLOW_FRAME_MS,
            gaps.count { it > VERY_SLOW_FRAME_MS },
        ),
    )
}

/** The wheel turned by [notches] (down if above zero) over the page. Only this window gets it. */
private fun turn(
    target: Component,
    notches: Int,
) = SwingUtilities.invokeLater {
    val x = target.width * 6 / 10
    val y = target.height / 2
    val now = System.currentTimeMillis()
    target.dispatchEvent(MouseEvent(target, MouseEvent.MOUSE_MOVED, now, 0, x, y, 0, false))
    target.dispatchEvent(
        MouseWheelEvent(target, MouseEvent.MOUSE_WHEEL, now, 0, x, y, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, notches),
    )
}

/** What the window's drawing surface holds (not a picture of the screen). */
internal suspend fun picture(
    layer: SkiaLayer,
    file: File,
) {
    val bitmap = runCatching { layer.screenshot() }.getOrNull() ?: return
    withContext(Dispatchers.IO) {
        Image.makeFromBitmap(bitmap).encodeToData(EncodedImageFormat.PNG)?.let { file.writeBytes(it.bytes) }
    }
}

private fun find(
    component: Component,
    matches: (Component) -> Boolean,
): Component? {
    val inside = (component as? Container)?.components?.firstNotNullOfOrNull { find(it, matches) }
    return inside ?: component.takeIf(matches)
}

/** The playlist to scroll: made from searches the first time, so every row has its own picture. */
private suspend fun scrollPlaylist(library: Library): String? {
    suspend fun existing() = library.playlists.all().first().firstOrNull { it.title == PLAYLIST_NAME }?.id
    existing()?.let { return it }
    val songs = LinkedHashMap<String, Track>()
    withContext(Dispatchers.IO) {
        val words =
            "love night rock pop jazz remix acoustic dance classical indie country latin soul metal lofi piano guitar " +
                "summer rain dream fire heart blue gold moon road city home time light star river sun ocean winter"
        for (word in words.split(' ')) {
            var result = YouTube.search(word, SearchFilter.FILTER_SONG).getOrNull() ?: continue
            for (page in 1..3) {
                result.items.filterIsInstance<SongItem>().forEach { songs.getOrPut(it.id) { it.toTrack() } }
                val next = result.continuation ?: break
                if (songs.size >= PLAYLIST_SIZE) break
                result = YouTube.searchContinuation(next).getOrNull() ?: break
            }
            if (songs.size >= PLAYLIST_SIZE) break
        }
    }
    Log.i("perf", "Scroll: ${songs.size} songs found for the playlist")
    if (songs.isEmpty()) return null
    library.playlists.create(PLAYLIST_NAME, songs.values.take(PLAYLIST_SIZE)).join()
    return existing()
}

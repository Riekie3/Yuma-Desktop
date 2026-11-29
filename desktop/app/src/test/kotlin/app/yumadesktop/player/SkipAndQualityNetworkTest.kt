/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.settings.LowDataModeKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.stream.AudioQualityKey
import app.yumadesktop.stream.ResolvedStream
import app.yumadesktop.stream.SettingsStreamSource
import app.yumadesktop.stream.StreamResolver
import app.yumadesktop.youtube.YouTubeSession
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** Done check of task 2.11, with the real player and (for the quality part) real YouTube. */
class SkipAndQualityNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun aForcedBadAddressIsRetriedThenSkippedToTheNextSong() {
        val asked = CopyOnWriteArrayList<String>()
        val server =
            HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext("/") { exchange ->
                    asked += exchange.requestURI.path
                    exchange.sendResponseHeaders(403, -1)
                    exchange.close()
                }
                start()
            }
        val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
        val resolver = StreamResolver(YouTubeSession(settings), temp.newFolder("cache"))
        val real = SettingsStreamSource(resolver, settings)
        val resolved = CopyOnWriteArrayList<String>()
        // The first song's address is forced to be one that refuses; the second is a real song.
        val streams =
            StreamSource { id ->
                resolved += id
                if (id == "broken-song") {
                    ResolvedStream(
                        id, "http://127.0.0.1:${server.address.port}/refused", emptyMap(), 251, "audio/webm",
                        150_000, 200_000, null, Long.MAX_VALUE, "TEST", "anon",
                    )
                } else {
                    real.resolve(id)
                }
            }
        val notices = Notices()
        val shown = CopyOnWriteArrayList<Notice>()
        val listening = CoroutineScope(Dispatchers.Unconfined)
        listening.launch(start = CoroutineStart.UNDISPATCHED) { notices.messages.collect { shown += it } }
        val player = PlayerController(streams, { MpvPlayerEngine.create("null") }, notices = notices)
        try {
            val started = System.currentTimeMillis()
            player.play(
                listOf(Track("broken-song", "Broken", "Nobody"), Track("X-Xxqt6Xdio", "Clair de lune", "Debussy")),
            )
            waitFor("the next song plays", 60_000) {
                player.queue.state.value.currentIndex == 1 &&
                    player.state.value.status == PlaybackStatus.PLAYING && player.positionMs.value > 1_000
            }
            println("SKIP: next song playing after ${System.currentTimeMillis() - started} ms; asked $resolved, server got $asked")
            println("SKIP: message $shown, state ${player.state.value}")
            assertEquals(listOf("broken-song", "broken-song", "X-Xxqt6Xdio"), resolved.toList())
            assertEquals(2, asked.size)
            assertEquals(listOf<Notice>(Notice.SongSkipped("Broken")), shown.toList())
        } finally {
            player.close()
            listening.cancel()
            server.stop(0)
            runBlocking { settings.close() }
        }
    }

    @Test
    fun theQualitySettingChangesTheChosenFormat() =
        runBlocking {
            val settings = SettingsStore(File(temp.root, "q.preferences_pb"))
            val resolver = StreamResolver(YouTubeSession(settings), temp.newFolder("cache2"))
            val source = SettingsStreamSource(resolver, settings)
            try {
                suspend fun pick(name: String): ResolvedStream {
                    val stream = source.resolve("X-Xxqt6Xdio")
                    println("QUALITY $name: itag ${stream.itag}, ${stream.bitrate / 1000} kbps, ${stream.mimeType}")
                    return stream
                }
                val auto = pick("Auto")
                settings.set(AudioQualityKey, "HIGH")
                val high = pick("High")
                settings.set(AudioQualityKey, "LOW")
                val low = pick("Low")
                settings.set(AudioQualityKey, "AUTO")
                settings.set(LowDataModeKey, true)
                val lowData = pick("Auto with Low Data Mode")
                assertTrue(low.bitrate <= 70_000)
                assertTrue(high.bitrate in (low.bitrate + 1)..160_000)
                assertTrue(auto.bitrate >= high.bitrate)
                assertEquals(low.itag, lowData.itag)
            } finally {
                settings.close()
            }
        }
}

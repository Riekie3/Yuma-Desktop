/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.stream

import app.yumadesktop.player.MpvPlayerEngine
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerEvent
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.innertube.SearchFilter
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.system.measureTimeMillis

/**
 * Done check of task 2.2, against the real YouTube Music, signed out: resolves an audio stream
 * for 3 different songs and plays each in the libmpv engine (silent output, ~6 s each).
 * Run with `gradlew :app:networkTest`.
 */
class StreamResolverNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun resolvesAndPlaysThreeSongs() =
        runBlocking {
            val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
            val session = YouTubeSession(settings)
            val resolver = StreamResolver(session, temp.newFolder("cache"))
            val engine = MpvPlayerEngine.create(audioOutput = "null")
            try {
                session.prepare() // language and country, as the app's search does
                assertNull("test must be signed out", YouTube.cookie)
                val queries = listOf("Adele Someone Like You", "Queen Bohemian Rhapsody", "Daft Punk Get Lucky")
                val songs =
                    queries.map { query ->
                        YouTube
                            .search(query, SearchFilter.FILTER_SONG)
                            .getOrThrow()
                            .items
                            .filterIsInstance<SongItem>()
                            .first()
                    }
                assertEquals("3 different songs", 3, songs.map { it.id }.distinct().size)

                for (song in songs) {
                    lateinit var stream: ResolvedStream
                    val ms = measureTimeMillis { stream = resolver.resolve(song.id, AudioQuality.AUTO) }
                    println("${song.title} (${song.id}): $stream, resolved in $ms ms, expires in ${(stream.expiresAtMs - System.currentTimeMillis()) / 60_000} min")
                    assertTrue(stream.url.startsWith("https://"))
                    assertTrue(stream.mimeType.startsWith("audio/"))
                    assertTrue("expires later", stream.expiresAtMs > System.currentTimeMillis() + 10 * 60_000)

                    // The second request comes from the cache.
                    val cachedMs = measureTimeMillis { assertSame(stream, resolver.resolve(song.id, AudioQuality.AUTO)) }
                    assertTrue("cache took $cachedMs ms", cachedMs < 200)

                    val errors = mutableListOf<PlayerEvent>()
                    val watcher = launch(start = CoroutineStart.UNDISPATCHED) { engine.events.collect { errors += it } }
                    engine.load(stream.url, stream.headers)
                    withTimeout(20_000) { engine.status.first { it == PlaybackStatus.PLAYING } }
                    val duration = withTimeout(10_000) { engine.durationMs.first { it != null } }!!
                    withTimeout(20_000) { engine.positionMs.first { it >= 3_000 } }
                    watcher.cancel()
                    println("  played ${engine.positionMs.value} ms of $duration ms, YouTube says ${stream.durationMs} ms")
                    assertEquals("no player errors", emptyList<PlayerEvent>(), errors)
                    assertTrue("full song, not a preview", duration > 60_000)
                    stream.durationMs?.let { assertTrue("length matches", kotlin.math.abs(it - duration) < 3_000) }
                    engine.stop()
                }

                val low = resolver.resolve(songs.first().id, AudioQuality.LOW)
                println("LOW quality: $low")
                assertTrue("LOW picks a smaller stream", low.bitrate <= 80_000)
            } finally {
                engine.close()
                settings.close()
            }
        }

    /** When the fast first client fails, the next ones (which need the player script) take over. */
    @Test
    fun fallsBackWhenTheFirstClientFails() =
        runBlocking {
            val settings = SettingsStore(File(temp.root, "f.preferences_pb"))
            val session = YouTubeSession(settings)
            val cache = StreamUrlCache()
            val resolver = StreamResolver(session, temp.newFolder("cache2"), cache)
            val engine = MpvPlayerEngine.create(audioOutput = "null")
            try {
                session.prepare()
                val videoId =
                    YouTube
                        .search("Adele Hello", SearchFilter.FILTER_SONG)
                        .getOrThrow()
                        .items
                        .filterIsInstance<SongItem>()
                        .first()
                        .id
                val visionOs = StreamRequestHeaders.clientKey(moe.rukamori.archivetune.innertube.models.YouTubeClient.VISIONOS)
                cache.markClientFailed(videoId, visionOs, 403)

                // Signed out, YouTube currently refuses every other client (DECISIONS.md 2.2), so
                // either outcome is accepted, but a failure must be a clear, classified one.
                var outcome: Result<ResolvedStream>
                val ms = measureTimeMillis { outcome = runCatching { resolver.resolve(videoId, AudioQuality.AUTO) } }
                val stream = outcome.getOrNull()
                if (stream == null) {
                    val error = outcome.exceptionOrNull()
                    println("fallback: no stream after $ms ms: $error")
                    assertTrue("classified failure, got $error", error is StreamResolveException)
                    assertTrue("gave up in reasonable time ($ms ms)", ms < 45_000)
                    return@runBlocking
                }
                println("fallback: $stream in $ms ms")
                assertTrue("not the blocked client", !stream.client.startsWith("VISIONOS"))
                engine.load(stream.url, stream.headers)
                withTimeout(20_000) { engine.status.first { it == PlaybackStatus.PLAYING } }
                withTimeout(20_000) { engine.positionMs.first { it >= 2_000 } }
                println("  fallback stream plays")
            } finally {
                engine.close()
                settings.close()
            }
        }
}

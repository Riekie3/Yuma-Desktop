/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.download

import app.yumadesktop.library.TestLibrary
import app.yumadesktop.network.AppNetwork
import app.yumadesktop.player.toTrack
import app.yumadesktop.stream.StreamResolver
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.innertube.SearchFilter
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Task 9.3 live check: ONE real song, signed out, through the app's own parts (resolver at the
 * chosen quality, app network, download engine, download store).
 * Run: `gradlew :app:networkTest --tests "*DownloadEngineNetworkTest*"`
 */
class DownloadEngineNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun downloadsOneRealSong() =
        runBlocking {
            val saved = TestLibrary(temp.root)
            val session = YouTubeSession(saved.settings)
            val resolver = StreamResolver(session, temp.newFolder("cache"))
            val store = DownloadStore(File(temp.root, "downloads"), saved.database)
            val engine = DownloadEngine(store, ResolverDownloadStreams(resolver, saved.settings), AppNetwork().calls)
            try {
                session.prepare()
                assertNull("signed out", YouTube.cookie)
                val song =
                    YouTube
                        .search("Adele Someone Like You", SearchFilter.FILTER_SONG)
                        .getOrThrow()
                        .items
                        .filterIsInstance<SongItem>()
                        .first()
                        .toTrack()
                val started = System.nanoTime()
                engine.start()
                engine.download(listOf(song))
                val end =
                    withTimeout(120_000) {
                        engine.state.first { s -> s.stopped != null || s.items.any { it.status == DownloadStatus.FAILED } || (s.items.isEmpty() && store.fileOf(song.id) != null) }
                    }
                val ms = (System.nanoTime() - started) / 1_000_000
                assertNull("queue not stopped: $end", end.stopped)
                val file = store.fileOf(song.id)!!
                val format = saved.database.getFormatById(downloadFormatId(song.id))!!
                println("LIVE ${song.title} (${song.id}): ${file.name}, ${file.length()} bytes in $ms ms, itag ${format.itag} ${format.mimeType} ${format.codecs}, loudness ${format.loudnessDb}")
                assertEquals("file is the stream's full length", format.contentLength, file.length())
                assertTrue("recorded", store.isDownloaded(song.id))
                assertTrue("a real song, not a scrap", file.length() > 1_000_000)
            } finally {
                engine.close()
                saved.close()
            }
        }
}

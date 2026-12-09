/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.download

import app.yumadesktop.library.TestLibrary
import app.yumadesktop.network.AppNetwork
import app.yumadesktop.network.NetworkConfig
import app.yumadesktop.network.ProxyConfig
import app.yumadesktop.player.MpvPlayerEngine
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.toTrack
import app.yumadesktop.player.waitFor
import app.yumadesktop.stream.SettingsStreamSource
import app.yumadesktop.stream.StreamResolver
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.innertube.SearchFilter
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.net.Proxy
import java.net.ServerSocket

/**
 * Task 9.4 live check, signed out: two real songs are downloaded, the app is cut off from the
 * internet and plays both; then one file is damaged and that song is streamed instead.
 * Run: `gradlew :app:networkTest --tests "*OfflinePlaybackNetworkTest*"`
 */
class OfflinePlaybackNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun realDownloadsPlayWithoutInternetAndADamagedOneIsStreamed() =
        runBlocking {
            val saved = TestLibrary(temp.root)
            val session = YouTubeSession(saved.settings)
            val resolver = StreamResolver(session, temp.newFolder("cache"))
            val network = AppNetwork()
            val store = DownloadStore(File(temp.root, "downloads"), saved.database)
            val downloader = DownloadEngine(store, ResolverDownloadStreams(resolver, saved.settings), network.calls)
            val player =
                PlayerController(
                    streams = OfflineStreamSource(store, SettingsStreamSource(resolver, saved.settings)),
                    engineFactory = { MpvPlayerEngine.create(audioOutput = "null") },
                )
            try {
                session.prepare()
                assertNull("signed out", YouTube.cookie)
                val songs =
                    YouTube
                        .search("Adele Someone Like You", SearchFilter.FILTER_SONG)
                        .getOrThrow()
                        .items
                        .filterIsInstance<SongItem>()
                        .take(2)
                        .map { it.toTrack() }
                downloader.start()
                downloader.download(songs)
                withTimeout(180_000) {
                    downloader.state.first { it.stopped != null || (it.items.isEmpty() && songs.all { s -> store.fileOf(s.id) != null }) }
                }
                songs.forEach { assertTrue("${it.id} downloaded", store.isDownloaded(it.id)) }

                val dead = ServerSocket(0).use { it.localPort } // nothing listens there
                network.apply(NetworkConfig(proxy = ProxyConfig(Proxy.Type.HTTP, "127.0.0.1", dead)))
                resolver.invalidate(songs[0].id) // forget the addresses used for downloading
                resolver.invalidate(songs[1].id)
                assertTrue("the app is cut off", YouTube.search("anything", SearchFilter.FILTER_SONG).isFailure)

                player.play(songs)
                for ((index, song) in songs.withIndex()) {
                    waitFor("song ${index + 1} playing", 20_000) {
                        player.state.value.track?.id == song.id && player.state.value.status == PlaybackStatus.PLAYING &&
                            player.positionMs.value > 1_000
                    }
                    val length = player.durationMs.value!!
                    println("LIVE offline: ${song.title} (${song.id}), ${length / 1000} s from ${store.fileOf(song.id)!!.name}")
                    assertTrue("a full song", length > 60_000)
                    player.seekTo(length - 3_000)
                }
                waitFor("the end of the list", 20_000) { player.state.value.status == PlaybackStatus.ENDED }
                assertNull(player.state.value.problem)

                network.apply(NetworkConfig())
                val file = store.fileOf(songs[0].id)!!
                RandomAccessFile(file, "rw").use { it.write(ByteArray(64)) }
                player.play(listOf(songs[0]))
                waitFor("the damaged song streaming", 60_000) {
                    player.state.value.status == PlaybackStatus.PLAYING && player.positionMs.value > 1_000
                }
                assertNull("forgotten", saved.database.getSongById(songs[0].id)?.song?.dateDownload)
                assertTrue("removed", !file.exists())
                assertNotNull("the other one is untouched", store.offlineCopy(songs[1].id))
                println("LIVE damaged file: forgotten, streaming at ${player.positionMs.value} ms of ${player.durationMs.value}")
            } finally {
                network.apply(NetworkConfig())
                player.close()
                downloader.close()
                saved.close()
            }
        }
}

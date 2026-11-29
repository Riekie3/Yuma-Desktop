/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.network

import app.yumadesktop.player.MpvPlayerEngine
import app.yumadesktop.player.PlaybackProblem
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.player.waitFor
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.sponsorblock.SponsorBlockRepository
import app.yumadesktop.sponsorblock.SponsorBlockSettings
import app.yumadesktop.sponsorblock.segmentsToSkip
import app.yumadesktop.stream.OkHttpStreamProbe
import app.yumadesktop.stream.SettingsStreamSource
import app.yumadesktop.stream.StreamResolver
import app.yumadesktop.ui.settings.NetworkForm
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.innertube.SearchFilter
import moe.rukamori.archivetune.innertube.YouTube
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.ServerSocket

/**
 * Done check of task 2.12 on the real services, wired as in the app: settings are saved as the
 * settings page does it, and the watcher applies them.
 */
class LiveProxyNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val video = "X-Xxqt6Xdio" // Debussy, Clair de lune
    private val network = AppNetwork()
    private val relay = StreamRelay(network.calls)
    private val settings by lazy { SettingsStore(File(temp.root, "s.preferences_pb")) }
    private val resolver by lazy {
        StreamResolver(YouTubeSession(settings), temp.newFolder("cache"), probe = OkHttpStreamProbe { network.client })
    }
    private var engine: MpvPlayerEngine? = null
    private val player by lazy {
        PlayerController(
            SettingsStreamSource(resolver, settings, network, relay),
            { MpvPlayerEngine.create("null").also { engine = it } },
        )
    }
    private val watcher by lazy {
        NetworkWatcher(settings, network) {
            resolver.clear()
            player.reload()
        }
    }

    @After
    fun tearDown() {
        watcher.close()
        player.close()
        relay.close()
        network.apply(NetworkConfig())
        runBlocking { settings.close() }
    }

    private fun save(form: NetworkForm) {
        val before = network.config
        runBlocking { settings.edit(form::writeTo) }
        waitFor("applied") { network.config != before }
    }

    private fun playsOn(from: Long) {
        waitFor("playing past $from", 60_000) {
            player.state.value.status == PlaybackStatus.PLAYING && player.positionMs.value > from
        }
    }

    private fun search() = runBlocking { YouTube.search("Adele Hello", SearchFilter.FILTER_SONG) }

    @Test
    fun everythingUsesTheProxyAndFailsWithoutIt() {
        watcher
        HttpTestProxy(login = "tester:pw").use { http ->
            save(NetworkForm(proxyOn = true, host = "127.0.0.1", port = "${http.port}", username = "tester", password = "pw"))
            runBlocking { YouTubeSession(settings).prepare() }
            assertTrue("search", search().isSuccess)
            player.play(listOf(Track(video, "Clair de lune", "Debussy")))
            playsOn(5_000)
            val playedFrom = engine!!.readProperty("path").orEmpty()
            println("LIVE player reads ${playedFrom.substringBeforeLast('/')}/…, position ${player.positionMs.value}")
            assertTrue(playedFrom.startsWith("http://127.0.0.1:"))
            runBlocking { SponsorBlockRepository(network.calls).segmentsToSkip("sOnqjkJTMaA", SponsorBlockSettings.Default) }
            val cover = Request.Builder().url("https://i.ytimg.com/vi/$video/default.jpg").build()
            network.calls.newCall(cover).execute().use { assertTrue("cover", it.isSuccessful) }
            val hosts = http.asked.map { it.substringBeforeLast(':') }.toSortedSet()
            println("LIVE HTTP proxy was asked for: $hosts")
            for (needed in listOf("youtube.com", "googlevideo.com", "sponsor.ajay.app", "ytimg.com")) {
                assertTrue("$needed not through the proxy", hosts.any { it.endsWith(needed) })
            }

            // Changing to a SOCKS proxy while playing: the song reopens through it and goes on.
            SocksTestProxy().use { socks ->
                val at = player.positionMs.value
                val load = player.loadNumber
                save(NetworkForm(proxyOn = true, type = "SOCKS", host = "127.0.0.1", port = "${socks.port}"))
                waitFor("reopened") { player.loadNumber > load }
                playsOn(at + 4_000)
                assertTrue("search", search().isSuccess)
                val socksHosts = socks.asked.map { it.substringBeforeLast(':') }.toSortedSet()
                println("LIVE SOCKS proxy was asked for: $socksHosts; song at ${player.positionMs.value} ms (was $at)")
                assertTrue(socksHosts.toString(), socksHosts.size >= 1 && socks.asked.isNotEmpty())
            }

            // A proxy that is not there: nothing may get through.
            val closed = ServerSocket(0).use { it.localPort }
            save(NetworkForm(proxyOn = true, host = "127.0.0.1", port = "$closed"))
            val failed = search()
            println("LIVE dead proxy: search ${failed.exceptionOrNull()?.javaClass?.simpleName}")
            assertTrue("search must fail", failed.isFailure)
            waitFor("the song reports it", 90_000) { player.state.value.problem != null }
            println("LIVE dead proxy: player ${player.state.value}")
            assertEquals(PlaybackProblem.NETWORK, player.state.value.problem)

            // Switched off again: direct, and playing.
            save(NetworkForm())
            assertTrue("search", search().isSuccess)
            player.togglePlayPause()
            playsOn(1_000)
            assertTrue(!engine!!.readProperty("path").orEmpty().startsWith("http://127.0.0.1:"))
        }
    }

    @Test
    fun dnsOverHttpsIsUsedWhenSwitchedOn() {
        watcher
        save(NetworkForm(dnsOn = true, provider = "Cloudflare"))
        runBlocking { YouTubeSession(settings).prepare() }
        assertTrue("search", search().isSuccess)
        player.play(listOf(Track(video, "Clair de lune", "Debussy")))
        playsOn(3_000)
        println("LIVE DoH Cloudflare: youtube.com -> ${network.client.dns.lookup("music.youtube.com").size} addresses, playing")
        // A DNS service that is not there: names cannot be found, which shows it is the one asked.
        player.pause()
        save(NetworkForm(dnsOn = true, provider = CUSTOM_DNS_PROVIDER, customUrl = "https://127.0.0.1:9/dns-query"))
        val failed = search()
        println("LIVE dead DoH: search ${failed.exceptionOrNull()?.javaClass?.simpleName}")
        assertTrue("search must fail", failed.isFailure)
    }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.network

import app.yumadesktop.sponsorblock.SponsorBlockRepository
import app.yumadesktop.sponsorblock.SponsorBlockSettings
import app.yumadesktop.sponsorblock.segmentsToSkip
import app.yumadesktop.stream.OkHttpStreamProbe
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.innertube.YouTube
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

/** Task 2.12, without the internet: everything asks the chosen proxy, or fails. */
class ProxyTest {
    private val network = AppNetwork()
    private val ranges = CopyOnWriteArrayList<String>()
    private val song = ByteArray(100_000) { (it % 251).toByte() }

    /** A web server on this computer, standing for the far end. */
    private val origin =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                val range = exchange.requestHeaders.getFirst("Range")
                ranges += "${exchange.requestHeaders.getFirst("X-Test")} $range"
                val from = range?.substringAfter('=')?.substringBefore('-')?.toInt() ?: 0
                exchange.responseHeaders.set("Content-Type", "audio/webm")
                if (range != null) {
                    exchange.responseHeaders.set("Content-Range", "bytes $from-${song.size - 1}/${song.size}")
                }
                exchange.sendResponseHeaders(if (range != null) 206 else 200, (song.size - from).toLong())
                exchange.responseBody.write(song, from, song.size - from)
                exchange.close()
            }
            start()
        }
    private val originUrl get() = "http://origin.test:${origin.address.port}/song"

    @After
    fun tearDown() {
        network.apply(NetworkConfig()) // YouTube's settings are shared by all tests
        origin.stop(0)
    }

    private fun proxy(
        type: Proxy.Type,
        port: Int,
        user: String = "",
        password: String = "",
    ) = NetworkConfig(ProxyConfig(type, "127.0.0.1", port, user, password))

    private fun fetch(url: String = originUrl): Int =
        network.calls.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (response.isSuccessful) assertEquals(song.size, response.body!!.bytes().size)
            response.code
        }

    @Test
    fun requestsGoThroughAnHttpProxyWithItsPassword() {
        HttpTestProxy(login = "me:secret").use { proxy ->
            network.apply(proxy(Proxy.Type.HTTP, proxy.port, "me", "secret"))
            assertEquals(200, fetch())
            assertEquals(listOf("origin.test:${origin.address.port}"), proxy.asked.toList())
            assertEquals("me:secret", proxy.logins.last())
        }
    }

    @Test
    fun aWrongPasswordIsTriedOnceThenReported() {
        HttpTestProxy(login = "me:secret").use { proxy ->
            network.apply(proxy(Proxy.Type.HTTP, proxy.port, "me", "wrong"))
            assertEquals(407, fetch())
            assertEquals(listOf("me:wrong"), proxy.logins.toList())
            assertTrue(proxy.asked.isEmpty())
        }
    }

    @Test
    fun requestsGoThroughASocksProxyWhichAlsoLooksUpTheName() {
        SocksTestProxy().use { proxy ->
            network.apply(proxy(Proxy.Type.SOCKS, proxy.port, "me", "secret"))
            assertEquals(200, fetch())
            assertEquals(listOf("origin.test:${origin.address.port}"), proxy.asked.toList())
            assertEquals(listOf("me:secret"), proxy.logins.toList())
        }
    }

    @Test
    fun aSocksProxyIsNeverGivenTheWindowsUserName() {
        SocksTestProxy().use { proxy ->
            network.apply(proxy(Proxy.Type.SOCKS, proxy.port))
            assertEquals(200, fetch())
            val windowsUser = System.getProperty("user.name")
            assertTrue(proxy.logins.none { it.startsWith("$windowsUser:", ignoreCase = true) })
        }
    }

    @Test(expected = IOException::class)
    fun aProxyThatIsNotThereFailsInsteadOfGoingDirect() {
        val closed = ServerSocket(0).use { it.localPort }
        network.apply(proxy(Proxy.Type.HTTP, closed))
        // The far end is reachable directly: only the proxy is missing.
        fetch("http://127.0.0.1:${origin.address.port}/song")
    }

    @Test
    fun youTubeSponsorBlockAndTheStreamCheckAllAskTheProxy() {
        HttpTestProxy(forward = false).use { proxy ->
            network.apply(proxy(Proxy.Type.HTTP, proxy.port))
            runBlocking {
                assertTrue(YouTube.visitorData().isFailure)
                val sponsorBlock = SponsorBlockRepository(network.calls)
                assertTrue(
                    runCatching { sponsorBlock.segmentsToSkip("sOnqjkJTMaA", SponsorBlockSettings.Default) }.isFailure,
                )
                OkHttpStreamProbe { network.client }.check("https://stream.test/song", emptyMap())
            }
            val hosts = proxy.asked.map { it.substringBeforeLast(':') }.toSet()
            assertTrue(hosts.toString(), hosts.containsAll(listOf("sponsor.ajay.app", "stream.test")))
            assertTrue(hosts.toString(), hosts.any { it.endsWith("youtube.com") })
        }
    }

    /** Task 4.6: the Spotify module makes its own connections (OkHttp and HttpURLConnection). */
    @Test
    fun connectionsMadeOutsideTheAppAlsoAskTheProxy() {
        HttpTestProxy(forward = false).use { proxy ->
            network.apply(proxy(Proxy.Type.HTTP, proxy.port))
            runCatching { OkHttpClient().newCall(Request.Builder().url("http://spotify.test/a").build()).execute().close() }
            runCatching {
                val connection = URI("http://open.spotify.test/b").toURL().openConnection() as HttpURLConnection
                connection.connectTimeout = 5_000
                connection.readTimeout = 5_000
                connection.responseCode
            }
            val hosts = proxy.asked.map { it.substringBeforeLast(':') }.toSet()
            assertTrue(hosts.toString(), hosts.containsAll(listOf("spotify.test", "open.spotify.test")))
        }
        // Without a proxy, Java's own choice stands again; this computer is never proxied.
        network.apply(NetworkConfig())
        assertEquals(listOf(Proxy.NO_PROXY), ProxySelector.getDefault().select(URI("http://spotify.test/")))
        assertTrue(FollowingProxySelector.isLocal("127.0.0.1"))
        assertTrue(FollowingProxySelector.isLocal("[::1]"))
        assertTrue(FollowingProxySelector.isLocal("localhost"))
        assertTrue(!FollowingProxySelector.isLocal("open.spotify.com"))
    }

    @Test
    fun settingsBecomeAProxyOnlyWhenComplete() {
        assertNull(proxyConfig(Proxy.Type.HTTP, "  ", 8080, "", ""))
        assertNull(proxyConfig(Proxy.Type.HTTP, "host", null, "", ""))
        assertNull(proxyConfig(Proxy.Type.HTTP, "host", 70_000, "", ""))
        assertNull(proxyConfig(Proxy.Type.HTTP, "http://host", 80, "", ""))
        val made = proxyConfig(Proxy.Type.SOCKS, " 10.0.0.1 ", 1080, "me", "secret")!!
        assertEquals("10.0.0.1", made.host)
        assertTrue("no password in logs", "secret" !in made.toString())
        assertEquals("https://dns.google/dns-query", dohUrl("Google", ""))
        assertEquals("https://cloudflare-dns.com/dns-query", dohUrl("unknown", ""))
        assertNull(dohUrl(CUSTOM_DNS_PROVIDER, "http://dns.test"))
        assertEquals("https://dns.test/q", dohUrl(CUSTOM_DNS_PROVIDER, " https://dns.test/q "))
    }

    @Test
    fun theRelayPassesOnHeadersAndPartsAndOnlyKnownNames() {
        HttpTestProxy().use { proxy ->
            network.apply(proxy(Proxy.Type.HTTP, proxy.port))
            StreamRelay(network.calls).use { relay ->
                val address = relay.register(originUrl, mapOf("X-Test" to "yes"))
                assertTrue(address, address.startsWith("http://127.0.0.1:"))
                val direct = OkHttpClient() // the player connects to the relay directly
                val request = Request.Builder().url(address).header("Range", "bytes=99000-").build()
                direct.newCall(request).execute().use { response ->
                    assertEquals(206, response.code)
                    assertEquals("bytes 99000-99999/100000", response.header("Content-Range"))
                    assertEquals(song.copyOfRange(99_000, 100_000).toList(), response.body!!.bytes().toList())
                }
                assertEquals(listOf("yes bytes=99000-"), ranges.toList())
                assertEquals(1, proxy.asked.size)
                val guessed = address.substringBeforeLast('/') + "/00000000000000000000000000000000"
                direct.newCall(Request.Builder().url(guessed).build()).execute().use { assertEquals(404, it.code) }
                assertEquals("nothing was fetched for it", 1, proxy.asked.size)
            }
        }
    }
}

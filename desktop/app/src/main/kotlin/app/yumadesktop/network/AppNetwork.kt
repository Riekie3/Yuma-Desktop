/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.network

import app.yumadesktop.platform.Log
import moe.rukamori.archivetune.innertube.YouTube
import okhttp3.Call
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.Authenticator
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy

/**
 * The one place that knows how to reach the internet. Everything that connects asks it: the
 * shared [client] (stream checks, the player's relay, pictures, SponsorBlock) and the YouTube
 * Music client of the shared modules. A change applies to every new connection.
 */
class AppNetwork {
    @Volatile
    var config = NetworkConfig()
        private set

    @Volatile
    var client: OkHttpClient = build(NetworkConfig())
        private set

    /** For parts that keep what they are given: always uses the current [client]. */
    val calls: Call.Factory = Call.Factory { request -> client.newCall(request) }

    init {
        // Parts with their own connections (the Spotify module, task 4.6) ask Java's default
        // proxy chooser; it follows the proxy chosen here.
        FollowingProxySelector.install()
    }

    /** Returns true when something changed. */
    @Synchronized
    fun apply(chosen: NetworkConfig): Boolean {
        if (chosen == config) return false
        val old = client
        client = build(chosen)
        config = chosen
        applyToYouTube(chosen, client.dns)
        FollowingProxySelector.proxy = chosen.proxy?.toJava()
        applySocksLogin(chosen.proxy)
        old.connectionPool.evictAll() // no connection made the old way is used again
        Log.i("network", describe(chosen))
        return true
    }

    private fun build(chosen: NetworkConfig): OkHttpClient {
        val builder = OkHttpClient.Builder()
        val proxy = chosen.proxy
        if (proxy != null) {
            builder.proxy(proxy.toJava())
            if (proxy.type == Proxy.Type.HTTP && proxy.username.isNotEmpty()) {
                builder.proxyAuthenticator { _, response ->
                    // Asked again after sending the password: it is wrong, so give up.
                    if (response.request.header("Proxy-Authorization") != null) {
                        null
                    } else {
                        response.request
                            .newBuilder()
                            .header("Proxy-Authorization", Credentials.basic(proxy.username, proxy.password))
                            .build()
                    }
                }
            }
        } else {
            chosen.dohUrl?.let { builder.dns(overHttps(it)) }
        }
        return builder.build()
    }

    /** DNS-over-HTTPS, except for this computer and plain local names, which only it knows. */
    private fun overHttps(url: String): Dns {
        val secure = YouTube.createDnsOverHttps(url)
        return object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                if (hostname == "localhost" || '.' !in hostname) {
                    Dns.SYSTEM.lookup(hostname)
                } else {
                    secure.lookup(hostname)
                }
        }
    }

    private fun applyToYouTube(
        chosen: NetworkConfig,
        dns: Dns,
    ) {
        val proxy = chosen.proxy
        // The user name and password first, so the client is never built with an old pair.
        YouTube.proxyUsername = proxy?.username?.takeIf { it.isNotEmpty() }
        YouTube.proxyPassword = proxy?.password?.takeIf { it.isNotEmpty() }
        YouTube.dns = dns
        YouTube.proxy = proxy?.toJava()
    }

    /**
     * Java asks this for a SOCKS proxy's login. Without an answer it would send the Windows
     * user name, so a blank one is given when none is set.
     */
    private fun applySocksLogin(proxy: ProxyConfig?) {
        if (proxy?.type != Proxy.Type.SOCKS) {
            Authenticator.setDefault(null)
            return
        }
        Authenticator.setDefault(
            object : Authenticator() {
                override fun getPasswordAuthentication(): PasswordAuthentication? =
                    if (requestingPort == proxy.port) {
                        PasswordAuthentication(proxy.username.ifEmpty { "anonymous" }, proxy.password.toCharArray())
                    } else {
                        null
                    }
            },
        )
    }

    private fun ProxyConfig.toJava() = Proxy(type, InetSocketAddress.createUnresolved(host, port))

    private fun describe(chosen: NetworkConfig) =
        when {
            chosen.proxy != null -> "Connecting through ${chosen.proxy}"
            chosen.dohUrl != null -> "Connecting directly, DNS over HTTPS at ${chosen.dohUrl}"
            else -> "Connecting directly"
        }
}

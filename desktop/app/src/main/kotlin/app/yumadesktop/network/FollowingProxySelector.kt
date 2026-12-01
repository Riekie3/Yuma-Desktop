/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.network

import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/**
 * Java's default proxy chooser, made to follow the app's proxy setting. It is what connections
 * built outside [AppNetwork] use (OkHttp and HttpURLConnection without a proxy of their own,
 * e.g. the Spotify module). With no app proxy, Java's own choice stands. This computer's own
 * addresses never go through the proxy. (DNS over HTTPS can't be passed on this way: those
 * connections look names up the normal way.)
 */
internal object FollowingProxySelector : ProxySelector() {
    @Volatile
    var proxy: Proxy? = null

    private var original: ProxySelector? = null

    @Synchronized
    fun install() {
        val current = getDefault()
        if (current === this) return
        original = current
        setDefault(this)
    }

    override fun select(uri: URI): List<Proxy> {
        val chosen = proxy
        if (chosen == null || isLocal(uri.host)) return original?.select(uri) ?: listOf(Proxy.NO_PROXY)
        return listOf(chosen)
    }

    override fun connectFailed(
        uri: URI?,
        address: SocketAddress?,
        error: IOException?,
    ) {
        original?.connectFailed(uri, address, error)
    }

    internal fun isLocal(host: String?): Boolean {
        if (host.isNullOrEmpty()) return true
        val bare = host.removePrefix("[").removeSuffix("]")
        if (bare.equals("localhost", ignoreCase = true)) return true
        // Only literal addresses are checked; names are never looked up here.
        val literal = bare.all { it.isDigit() || it == '.' } || ':' in bare
        return literal && runCatching { InetAddress.getByName(bare).isLoopbackAddress }.getOrDefault(false)
    }
}

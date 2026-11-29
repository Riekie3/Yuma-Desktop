/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.network

import java.io.DataInputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A tiny proxy on this computer that writes down what is asked of it. */
abstract class TestProxy : AutoCloseable {
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val open = CopyOnWriteArrayList<Socket>()
    val port: Int get() = server.localPort

    /** "host:port" of every connection asked for. */
    val asked = CopyOnWriteArrayList<String>()

    /** The logins received, as "user:password". */
    val logins = CopyOnWriteArrayList<String>()

    protected fun start() {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                open += client
                thread(isDaemon = true) { runCatching { serve(client) }.also { client.close() } }
            }
        }
    }

    protected abstract fun serve(client: Socket)

    protected fun connect(
        host: String,
        port: Int,
    ): Socket {
        // Names ending in .test only exist for the proxy: they mean this computer.
        val address = if (host.endsWith(".test")) "127.0.0.1" else host
        return Socket(address, port).also { open += it }
    }

    /** Copies both ways until either side is done. */
    protected fun pipe(
        client: Socket,
        target: Socket,
    ) {
        val up = thread(isDaemon = true) { runCatching { client.getInputStream().copyTo(target.getOutputStream()) } }
        runCatching { target.getInputStream().copyTo(client.getOutputStream()) }
        target.close()
        client.close()
        up.join(1_000)
    }

    override fun close() {
        server.close()
        open.forEach { it.close() }
    }
}

/** An HTTP proxy. With [forward] false it only notes the request and answers 502. */
class HttpTestProxy(
    private val login: String? = null,
    private val forward: Boolean = true,
) : TestProxy() {
    init {
        start()
    }

    override fun serve(client: Socket) {
        val input = client.getInputStream()
        val output = client.getOutputStream()
        while (true) {
            val request = readLine(input) ?: return
            val headers = generateSequence { readLine(input)?.takeIf { it.isNotEmpty() } }.toList()
            val (method, address) = request.split(' ')
            val given =
                headers
                    .firstOrNull { it.startsWith("Proxy-Authorization: Basic ", ignoreCase = true) }
                    ?.substringAfterLast(' ')
                    ?.let { String(Base64.getDecoder().decode(it)) }
            if (given != null) logins += given
            if (login != null && given != login) {
                output.write(
                    ("HTTP/1.1 407 Proxy Authentication Required\r\nProxy-Authenticate: Basic realm=\"t\"\r\n" +
                        "Content-Length: 0\r\n\r\n").toByteArray(),
                )
                output.flush()
                continue
            }
            val tunnel = method == "CONNECT"
            val authority = if (tunnel) address else address.substringAfter("://").substringBefore('/')
            val host = authority.substringBeforeLast(':', authority)
            val port = authority.substringAfterLast(':', "80").toInt()
            asked += "$host:$port"
            if (!forward) {
                output.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                output.flush()
                return
            }
            val target = connect(host, port)
            if (tunnel) {
                output.write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
                output.flush()
            } else {
                val path = "/" + address.substringAfter("://").substringAfter('/', "")
                val kept = headers.filterNot { it.startsWith("Proxy-", true) || it.startsWith("Connection:", true) }
                target.getOutputStream().write(
                    (listOf("$method $path HTTP/1.1") + kept + "Connection: close" + "" + "").joinToString("\r\n").toByteArray(),
                )
            }
            pipe(client, target)
            return
        }
    }

    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (true) {
            val next = input.read()
            if (next < 0) return line.takeIf { it.isNotEmpty() }?.toString()
            if (next == '\n'.code) return line.toString().trimEnd('\r')
            line.append(next.toChar())
        }
    }
}

/** A SOCKS5 proxy that asks for a login when the app offers one. */
class SocksTestProxy : TestProxy() {
    init {
        start()
    }

    override fun serve(client: Socket) {
        val input = DataInputStream(client.getInputStream())
        val output = client.getOutputStream()
        check(input.read() == 5) { "not SOCKS5" }
        val methods = ByteArray(input.read()).also(input::readFully)
        val withLogin = 2.toByte() in methods
        output.write(byteArrayOf(5, if (withLogin) 2 else 0))
        if (withLogin) {
            input.read()
            fun text() = String(ByteArray(input.read()).also(input::readFully))
            logins += text() + ":" + text()
            output.write(byteArrayOf(1, 0))
        }
        val head = ByteArray(4).also(input::readFully)
        val host =
            when (head[3].toInt()) {
                1 -> InetAddress.getByAddress(ByteArray(4).also(input::readFully)).hostAddress
                3 -> String(ByteArray(input.read()).also(input::readFully))
                else -> InetAddress.getByAddress(ByteArray(16).also(input::readFully)).hostAddress
            }
        val port = input.readUnsignedShort()
        asked += "$host:$port"
        val target = connect(host, port)
        output.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        pipe(client, target)
    }
}

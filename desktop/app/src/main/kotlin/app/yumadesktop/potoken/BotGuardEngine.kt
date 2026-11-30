/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from the BotGuardEngine class in
 * app/src/main/kotlin/moe/rukamori/archivetune/utils/potoken/BotGuardTokenGenerator.kt @ 525b6cf.
 * Desktop changes: a hidden off-screen Chromium page (KCEF) instead of an Android WebView. With
 * this browser build, a page body served by the app arrives empty and Chromium's message router
 * and console events don't reach Java (checked 2026-12-01; KCEF's own script calls, which use the
 * router, never answered in task 4.1 either). So an empty page is served at www.youtube.com, the
 * ported page's scripts are run into it, and the page talks back through requests that the app
 * answers itself instead of a JavaScript interface. The two keys come
 * from YouTube's player script at run time (PoTokenKeys) instead of being written in the code;
 * the HTTP calls go through the app's own connection (proxy / DNS settings) and send the
 * browser's real user agent; mint requests are matched by a number, not by the identifier.
 */
package app.yumadesktop.potoken

import app.yumadesktop.platform.Log
import dev.datlag.kcef.KCEFBrowser
import dev.datlag.kcef.KCEFClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.browser.CefRendering
import org.cef.callback.CefCallback
import org.cef.handler.CefLoadHandler
import org.cef.handler.CefLoadHandlerAdapter
import org.cef.handler.CefRenderHandlerAdapter
import org.cef.handler.CefRequestHandler
import org.cef.handler.CefRequestHandlerAdapter
import org.cef.handler.CefResourceHandler
import org.cef.handler.CefResourceHandlerAdapter
import org.cef.handler.CefResourceRequestHandler
import org.cef.handler.CefResourceRequestHandlerAdapter
import org.cef.misc.BoolRef
import org.cef.misc.IntRef
import org.cef.misc.StringRef
import org.cef.network.CefRequest
import org.cef.network.CefResponse
import java.awt.Rectangle
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** One started BotGuard that can mint tokens until [expiresAtMs]. */
interface BotGuard {
    val expiresAtMs: Long

    /** A token bound to [identifier] (a video id, or the visitor / account id). */
    suspend fun mint(identifier: String): String

    fun close()
}

/**
 * Runs YouTube's BotGuard check in a hidden Chromium page (never shown, no window) and mints
 * tokens with it. Steps, as on Android: the page loads; YouTube's `Create` gives the challenge,
 * which runs in the page; `GenerateIT` turns its answer into an integrity token; the page makes
 * a minter from it. Every step can fail; [fatal] then ends everything waiting.
 */
internal class BotGuardEngine private constructor(
    private val client: KCEFClient,
    private val keys: BotGuardKeys,
    http: OkHttpClient,
    private val script: String,
    private val clock: () -> Long,
) : BotGuard {
    private val http = http.newBuilder().callTimeout(HTTP_TIMEOUT_S, TimeUnit.SECONDS).build()
    private val closed = AtomicBoolean(false)
    private val scriptsRun = AtomicBoolean(false)
    private val nextMintId = AtomicLong()
    private val pageLoaded = CompletableDeferred<String>()
    private val botGuardReady = CompletableDeferred<String>()
    private val minterReady = CompletableDeferred<Unit>()
    private val pendingMints = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private var browser: KCEFBrowser? = null

    @Volatile
    private var failure: Exception? = null

    @Volatile
    override var expiresAtMs: Long = 0
        private set

    override suspend fun mint(identifier: String): String {
        check(!closed.get()) { "BotGuard engine closed" }
        val id = nextMintId.incrementAndGet().toString()
        val answer = CompletableDeferred<String>()
        pendingMints[id] = answer
        failure?.let { throw it }
        try {
            run(
                """
                try {
                    obtainPoToken(${stringToJsUint8Array(identifier)}).then(function (u8) {
                        BotGuardBridge.onMintOk("$id", u8.join(","));
                    }).catch(function (e) {
                        BotGuardBridge.onMintErr("$id", e + "\n" + (e.stack || ""));
                    });
                } catch (e) { BotGuardBridge.onMintErr("$id", e + "\n" + e.stack); }
                """.trimIndent(),
            )
            return answer.await()
        } finally {
            pendingMints.remove(id)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val stopped = PoTokenException("BotGuard engine closed")
        failAll(stopped)
        runCatching {
            browser?.close(true)
            client.dispose()
        }.onFailure { Log.w(TAG, "BotGuard page did not close cleanly", it) }
    }

    /** Opens the hidden page and runs the steps until the minter is ready. */
    private suspend fun bootstrap() {
        open()
        val userAgent =
            withTimeoutOrNull(PAGE_START_MS) { pageLoaded.await() }
                ?: throw PoTokenException("The BotGuard page's scripts did not start")
        Log.i(TAG, "BotGuard page loaded, asking YouTube for the challenge")

        val challenge = parseCreateChallenge(post(CREATE_URL, jsonList(keys.requestKey), userAgent))
        run(
            """
            try {
                var data = $challenge;
                runBotGuard(data).then(function (r) {
                    this.webPoSignalOutput = r.webPoSignalOutput;
                    BotGuardBridge.onBotGuardReady(r.botguardResponse);
                }, function (e) { BotGuardBridge.onFatalError(e + "\n" + e.stack); });
            } catch (e) { BotGuardBridge.onFatalError(e + "\n" + e.stack); }
            """.trimIndent(),
        )
        val botGuardResponse = botGuardReady.await()

        val (integrityToken, lifetimeSeconds) =
            parseIntegrityToken(post(GENERATE_IT_URL, jsonList(keys.requestKey, botGuardResponse), userAgent))
        expiresAtMs = clock() + lifetimeSeconds * 1000 - EXPIRY_MARGIN_MS
        run(
            """
            try {
                this.integrityToken = $integrityToken;
                createPoTokenMinter(webPoSignalOutput, integrityToken).then(function () {
                    BotGuardBridge.onMinterReady();
                }).catch(function (e) { BotGuardBridge.onFatalError(e + "\n" + (e.stack || "")); });
            } catch (e) { BotGuardBridge.onFatalError(e + "\n" + e.stack); }
            """.trimIndent(),
        )
        minterReady.await()
        Log.i(TAG, "BotGuard ready for ${lifetimeSeconds / 60} min")
    }

    private fun open() {
        client.addRequestHandler(
            PageOnly(onMessage = ::onMessage) { fatal(PoTokenException("BotGuard page stopped: $it")) },
        )
        client.addLoadHandler(
            object : CefLoadHandlerAdapter() {
                override fun onLoadEnd(
                    browser: CefBrowser?,
                    frame: CefFrame?,
                    httpStatusCode: Int,
                ) {
                    if (frame?.isMain != true || !scriptsRun.compareAndSet(false, true)) return
                    if (DEBUG) Log.i(TAG, "BotGuard page shown ($httpStatusCode), running its scripts")
                    browser?.executeJavaScript(script, PAGE_URL, 1)
                }

                override fun onLoadError(
                    browser: CefBrowser?,
                    frame: CefFrame?,
                    errorCode: CefLoadHandler.ErrorCode?,
                    errorText: String?,
                    failedUrl: String?,
                ) {
                    if (frame?.isMain == true) fatal(PoTokenException("BotGuard page did not load: $errorCode"))
                }
            },
        )
        // Off-screen, so no window is made; nothing is ever drawn, and only rarely.
        val hidden = client.createBrowser(PAGE_URL, CefRendering.CefRenderingWithHandler(NoPainting, null), false)
        browser = hidden
        hidden.createImmediately()
        if (DEBUG) Log.i(TAG, "BotGuard page created")
        runCatching { hidden.setWindowlessFrameRate(1) }
    }

    /** Called on Chromium's network thread: only hands the message on. */
    private fun onMessage(request: String) {
        val parts =
            runCatching { Json.parseToJsonElement(request).jsonArray.map { it.jsonPrimitive.content } }
                .getOrElse { return Log.w(TAG, "Unreadable message from the BotGuard page") }
        val args = parts.drop(1)
        if (DEBUG) Log.i(TAG, "Page says: ${parts.firstOrNull()}")
        when (parts.firstOrNull()) {
            "pageLoaded" -> pageLoaded.complete(args.firstOrNull().orEmpty().ifEmpty { BROWSER_USER_AGENT })
            "botguardReady" -> botGuardReady.complete(args.firstOrNull().orEmpty())
            "minterReady" -> minterReady.complete(Unit)
            "fatal" -> fatal(classifyJsError(args.firstOrNull().orEmpty()))
            "mintOk" -> {
                val answer = pendingMints[args.getOrNull(0)] ?: return
                runCatching { commaSeparatedBytesToBase64(args.getOrNull(1).orEmpty()) }
                    .onSuccess { answer.complete(it) }
                    .onFailure { answer.completeExceptionally(PoTokenException("Unreadable token from the page")) }
            }
            "mintErr" -> {
                val error = args.getOrNull(1).orEmpty()
                Log.w(TAG, "Mint failed: ${firstLine(error)}")
                pendingMints[args.getOrNull(0)]?.completeExceptionally(classifyJsError(error))
            }
        }
    }

    private fun fatal(error: Exception) {
        Log.w(TAG, "BotGuard failed: ${firstLine(error.message.orEmpty())}")
        failAll(error)
    }

    private fun failAll(error: Exception) {
        if (failure == null) failure = error
        pageLoaded.completeExceptionally(error)
        botGuardReady.completeExceptionally(error)
        minterReady.completeExceptionally(error)
        pendingMints.values.forEach { it.completeExceptionally(error) }
    }

    private fun run(script: String) {
        val target = browser ?: throw PoTokenException("BotGuard page is not open")
        if (closed.get()) throw PoTokenException("BotGuard engine closed")
        target.executeJavaScript(script, PAGE_URL, 1)
    }

    private suspend fun post(
        url: String,
        body: String,
        userAgent: String,
    ): String {
        val request =
            Request
                .Builder()
                .url(url)
                .post(body.toRequestBody(JSON_PROTOBUF))
                .header("User-Agent", userAgent)
                .header("Accept", "application/json")
                .header("x-goog-api-key", keys.apiKey)
                .header("x-user-agent", "grpc-web-javascript/0.1")
                .build()
        return http.newCall(request).await().use { response ->
            if (response.code != 200) throw PoTokenException("BotGuard HTTP ${response.code} from ${url.substringAfterLast('/')}")
            withContext(Dispatchers.IO) { response.body?.string() } ?: throw PoTokenException("Empty BotGuard answer")
        }
    }

    /**
     * Serves an empty page at [PAGE_URL] (the scripts are run into it once it is there), takes the
     * page's messages from [BRIDGE_URL] requests (answered here, never sent anywhere), and stops
     * every other load: the page needs nothing else.
     */
    private class PageOnly(
        private val onMessage: (String) -> Unit,
        private val onGone: (String) -> Unit,
    ) : CefRequestHandlerAdapter() {
        private val resources =
            object : CefResourceRequestHandlerAdapter() {
                override fun onBeforeResourceLoad(
                    browser: CefBrowser?,
                    frame: CefFrame?,
                    request: CefRequest?,
                ): Boolean {
                    val url = request?.url.orEmpty()
                    return url != PAGE_URL && !url.startsWith(BRIDGE_URL)
                }

                override fun getResourceHandler(
                    browser: CefBrowser?,
                    frame: CefFrame?,
                    request: CefRequest?,
                ): CefResourceHandler? {
                    val url = request?.url.orEmpty()
                    if (url == PAGE_URL) return PageResponse(EMPTY_PAGE)
                    if (url.startsWith(BRIDGE_URL)) {
                        bridgeMessage(url)?.let(onMessage)
                        return PageResponse(ByteArray(0), status = 204)
                    }
                    return null
                }
            }

        override fun getResourceRequestHandler(
            browser: CefBrowser?,
            frame: CefFrame?,
            request: CefRequest?,
            isNavigation: Boolean,
            isDownload: Boolean,
            requestInitiator: String?,
            disableDefaultHandling: BoolRef?,
        ): CefResourceRequestHandler {
            // Bridge messages can hold tokens: only their kind is logged (by onMessage).
            if (DEBUG && request?.url?.startsWith(BRIDGE_URL) == false) Log.i(TAG, "Page asks for ${request.url.take(80)}")
            return resources
        }

        override fun onRenderProcessTerminated(
            browser: CefBrowser?,
            status: CefRequestHandler.TerminationStatus?,
        ) = onGone(status.toString())
    }

    private class PageResponse(
        private val bytes: ByteArray,
        private val status: Int = 200,
    ) : CefResourceHandlerAdapter() {
        private var offset = 0

        override fun processRequest(
            request: CefRequest?,
            callback: CefCallback?,
        ): Boolean {
            callback?.Continue()
            return true
        }

        override fun getResponseHeaders(
            response: CefResponse?,
            responseLength: IntRef?,
            redirectUrl: StringRef?,
        ) {
            response?.status = status
            response?.statusText = if (status == 200) "OK" else "No Content"
            response?.mimeType = "text/html"
            response?.setHeaderByName("Content-Type", "text/html; charset=utf-8", true)
            response?.setHeaderByName("Cache-Control", "no-store", true)
            responseLength?.set(bytes.size)
        }

        override fun readResponse(
            dataOut: ByteArray?,
            bytesToRead: Int,
            bytesRead: IntRef?,
            callback: CefCallback?,
        ): Boolean {
            val out = dataOut ?: return false
            val count = minOf(bytesToRead, bytes.size - offset)
            if (count <= 0) {
                bytesRead?.set(0)
                return false
            }
            System.arraycopy(bytes, offset, out, 0, count)
            offset += count
            bytesRead?.set(count)
            return true
        }
    }

    /** The page is never shown: a tiny view, and nothing done with what Chromium draws. */
    private object NoPainting : CefRenderHandlerAdapter() {
        override fun getViewRect(browser: CefBrowser?) = Rectangle(0, 0, 16, 16)
    }

    companion object {
        private const val TAG = "potoken"

        /** `-Dyuma.debugPoToken=true`: logs the page's steps and console (no tokens). */
        private val DEBUG = System.getProperty("yuma.debugPoToken") == "true"
        private const val CREATE_URL = "https://www.youtube.com/api/jnn/v1/Create"
        private const val GENERATE_IT_URL = "https://www.youtube.com/api/jnn/v1/GenerateIT"

        /** Upstream's base address for the page; the page itself is served by the app. */
        const val PAGE_URL = "https://www.youtube.com/"

        /** Where the page sends its messages (po_token.html); answered by the app. */
        const val BRIDGE_URL = "https://www.youtube.com/yuma-desktop-bridge?m="
        private const val EXPIRY_MARGIN_MS = 10 * 60 * 1000L
        private const val HTTP_TIMEOUT_S = 20L
        private val JSON_PROTOBUF = "application/json+protobuf".toMediaType()

        /** What is served at [PAGE_URL]. (Chromium here doesn't take a body from the app, so it stays empty.) */
        private val EMPTY_PAGE = "<!DOCTYPE html><html><head><title></title></head><body></body></html>".toByteArray()

        /** Time for the scripts to say the page has loaded. */
        private const val PAGE_START_MS = 15_000L

        /**
         * The scripts of the page ported from upstream's assets (resources/potoken/po_token.html),
         * in order, as one script that is run into the empty page.
         */
        fun loadPageScript(): String {
            val html =
                BotGuardEngine::class.java.getResourceAsStream("/potoken/po_token.html")?.use { it.readBytes().decodeToString() }
                    ?: throw PoTokenException("BotGuard page missing from the app")
            return pageScripts(html)
        }

        internal fun pageScripts(html: String): String =
            Regex("<script>(.*?)</script>", RegexOption.DOT_MATCHES_ALL)
                .findAll(html)
                .joinToString("\n;\n") { it.groupValues[1] }
                .ifBlank { throw PoTokenException("No scripts in the BotGuard page") }

        /** Opens a new page in [client] and runs it until it can mint; closes it again on failure. */
        suspend fun start(
            client: KCEFClient,
            keys: BotGuardKeys,
            http: OkHttpClient,
            script: String = loadPageScript(),
            clock: () -> Long = System::currentTimeMillis,
        ): BotGuardEngine {
            val engine = BotGuardEngine(client, keys, http, script, clock)
            try {
                engine.bootstrap()
                return engine
            } catch (error: Throwable) {
                engine.close()
                throw error
            }
        }

        /** The message in a bridge address, or null. */
        internal fun bridgeMessage(url: String): String? =
            url
                .takeIf { it.startsWith(BRIDGE_URL) }
                ?.substring(BRIDGE_URL.length)
                ?.let { runCatching { URLDecoder.decode(it, Charsets.UTF_8) }.getOrNull() }

        private fun jsonList(vararg values: String) = JsonArray(values.map(::JsonPrimitive)).toString()

        private fun firstLine(text: String) = text.lineSequence().firstOrNull().orEmpty().take(200)
    }
}

/** OkHttp's call as a suspending one that stops when the coroutine is cancelled. */
internal suspend fun Call.await(): Response =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(
                    call: Call,
                    e: IOException,
                ) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(
                    call: Call,
                    response: Response,
                ) {
                    if (continuation.isActive) continuation.resume(response) else response.close()
                }
            },
        )
    }

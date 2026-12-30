/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */
// Rebuilt from potoken/BotGuardEngine.kt: the same page, the same steps and the same interface,
// with a hidden WebView2 page of the window in place of the Chromium page. A change of the steps
// there has to be made here too. The page sends its messages with
// window.chrome.webview.postMessage instead of requests to a made-up address.
package app.yumadesktop.potoken

import app.yumadesktop.account.BrowserWindows
import app.yumadesktop.account.flag
import app.yumadesktop.account.step
import app.yumadesktop.account.text
import app.yumadesktop.platform.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** One started BotGuard that can mint tokens until [expiresAtMs]. */
interface BotGuard {
    val expiresAtMs: Long

    /** A token bound to [identifier] (a video id, or the visitor / account id). */
    suspend fun mint(identifier: String): String

    fun close()
}

/**
 * Runs YouTube's BotGuard check in a hidden page (never shown) and mints tokens with it. Steps:
 * the page loads; YouTube's `Create` gives the challenge, which runs in the page; `GenerateIT`
 * turns its answer into an integrity token; the page makes a minter from it. Every step can fail;
 * [fatal] then ends everything waiting.
 */
internal class BotGuardEngine private constructor(
    private val windows: BrowserWindows,
    private val keys: BotGuardKeys,
    http: OkHttpClient,
    private val script: String,
    private val clock: () -> Long,
) : BotGuard {
    private val http = http.newBuilder().callTimeout(HTTP_TIMEOUT_S, TimeUnit.SECONDS).build()
    private val page = nextPage.incrementAndGet()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val closed = AtomicBoolean(false)
    private val nextMintId = AtomicLong()
    private val pageLoaded = CompletableDeferred<String>()
    private val botGuardReady = CompletableDeferred<String>()
    private val minterReady = CompletableDeferred<Unit>()
    private val pendingMints = ConcurrentHashMap<String, CompletableDeferred<String>>()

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
        failAll(PoTokenException("BotGuard engine closed"))
        scope.cancel()
        windows.tell(NEED, step("close") { put("id", page) })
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

    /** An empty page at [PAGE_URL] in the window's hidden browser, with the page's scripts in it. */
    private suspend fun open() {
        val answer =
            windows.ask(
                NEED,
                step("open") {
                    put("id", page)
                    put("url", PAGE_URL)
                    put("script", POST_MESSAGE + script)
                },
            )
        if (answer?.flag("ok") != true) throw PoTokenException("The BotGuard page could not be opened")
        scope.launch {
            try {
                listen()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                fatal(PoTokenException("BotGuard page stopped: ${error.javaClass.simpleName}"))
            }
        }
    }

    /** Takes what the page says, as long as there is a page. */
    private suspend fun listen() {
        while (!closed.get()) {
            val answer = windows.await(NEED, step("next") { put("id", page) })
            if (closed.get()) return
            (answer?.get("messages") as? JsonArray)?.forEach { onMessage((it as? JsonPrimitive)?.content.orEmpty()) }
            val gone = answer?.text("gone")
            if (answer == null || gone != null || answer.flag("closed")) {
                return fatal(PoTokenException("BotGuard page stopped: ${gone.orEmpty()}"))
            }
        }
    }

    private fun onMessage(message: String) {
        val parts =
            runCatching { Json.parseToJsonElement(message).jsonArray.map { it.jsonPrimitive.content } }
                .getOrElse { return Log.w(TAG, "Unreadable message from the BotGuard page") }
        val args = parts.drop(1)
        when (parts.firstOrNull()) {
            "pageLoaded" -> pageLoaded.complete(args.firstOrNull().orEmpty().ifEmpty { BROWSER_USER_AGENT })
            "botguardReady" -> botGuardReady.complete(args.firstOrNull().orEmpty())
            "minterReady" -> minterReady.complete(Unit)
            "fatal" -> fatal(classifyJsError(args.firstOrNull().orEmpty()))
            "mintOk" -> {
                val answer = pendingMints[args.getOrNull(0).orEmpty()] ?: return
                runCatching { commaSeparatedBytesToBase64(args.getOrNull(1).orEmpty()) }
                    .onSuccess { answer.complete(it) }
                    .onFailure { answer.completeExceptionally(PoTokenException("Unreadable token from the page")) }
            }
            "mintErr" -> {
                val error = args.getOrNull(1).orEmpty()
                Log.w(TAG, "Mint failed: ${firstLine(error)}")
                pendingMints[args.getOrNull(0).orEmpty()]?.completeExceptionally(classifyJsError(error))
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

    private suspend fun run(script: String) {
        if (closed.get()) throw PoTokenException("BotGuard engine closed")
        val answer =
            windows.ask(
                NEED,
                step("run") {
                    put("id", page)
                    put("script", script)
                },
            )
        if (answer?.flag("ok") != true) throw PoTokenException("BotGuard page is not open")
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

    companion object {
        private const val TAG = "potoken"
        private const val NEED = "botguard"
        private const val CREATE_URL = "https://www.youtube.com/api/jnn/v1/Create"
        private const val GENERATE_IT_URL = "https://www.youtube.com/api/jnn/v1/GenerateIT"

        /** Upstream's base address for the page; the page itself is made by the window. */
        const val PAGE_URL = "https://www.youtube.com/"

        /** Where the old page sent its messages; kept for the tests of the message format. */
        const val BRIDGE_URL = "https://www.youtube.com/yuma-desktop-bridge?m="

        /** Put before the page's scripts: its own sender is replaced by the browser's. */
        private const val POST_MESSAGE =
            "yumaSend = function (name, args) { window.chrome.webview.postMessage(JSON.stringify([name].concat(args))); };\n"
        private const val EXPIRY_MARGIN_MS = 10 * 60 * 1000L
        private const val HTTP_TIMEOUT_S = 20L
        private val JSON_PROTOBUF = "application/json+protobuf".toMediaType()

        /** Time for the scripts to say the page has loaded. */
        private const val PAGE_START_MS = 15_000L

        private val nextPage = AtomicInteger()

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

        /** The message in a bridge address, or null. */
        internal fun bridgeMessage(url: String): String? =
            url
                .takeIf { it.startsWith(BRIDGE_URL) }
                ?.substring(BRIDGE_URL.length)
                ?.let { runCatching { URLDecoder.decode(it, Charsets.UTF_8) }.getOrNull() }

        /** Opens a new page in [client] and runs it until it can mint; closes it again on failure. */
        suspend fun start(
            client: BrowserWindows,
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

        private fun jsonList(vararg values: String) = JsonArray(values.map(::JsonPrimitive)).toString()

        private fun firstLine(text: String) = text.lineSequence().firstOrNull().orEmpty().take(200)
    }
}

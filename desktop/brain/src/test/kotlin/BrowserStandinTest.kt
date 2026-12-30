/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The stand-ins for the sign-in window and the token page, with a made-up window in place of
// WebView2 and made-up answers in place of YouTube. No cookie or token here is real.
package app.yumadesktop.brain

import app.yumadesktop.account.AccountStore
import app.yumadesktop.account.BrowserInstallException
import app.yumadesktop.account.BrowserRuntime
import app.yumadesktop.account.BrowserWindows
import app.yumadesktop.account.SPOTIFY_LOGIN_URL
import app.yumadesktop.account.SignInBrowser
import app.yumadesktop.account.SignInController
import app.yumadesktop.account.YOUTUBE_LOGIN_URL
import app.yumadesktop.account.proxyValue
import app.yumadesktop.network.ProxyConfig
import app.yumadesktop.potoken.BotGuardEngine
import app.yumadesktop.potoken.BotGuardKeys
import app.yumadesktop.potoken.PoTokenException
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.youtube.AccountApi
import app.yumadesktop.youtube.AccountState
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.innertube.models.AccountInfo
import re.muwmix.yuma.innertube.network.PlaybackAuthState
import java.io.File
import java.net.Proxy
import java.util.Locale

/** A made-up sign-in window: what it would see is set by the test. */
private class PretendWindow {
    var origin = "https://music.youtube.com"
    var loading = false
    var open = true
    var opens = true
    var cookie = ""
    var html = """<script>{"VISITOR_DATA":"made-up-visitor","DATASYNC_ID":"made-up-id||"}</script>"""

    /** What was asked, in order. */
    val asked = mutableListOf<String>()

    /** Called with each question, before it is answered. */
    var onAsk: (String) -> Unit = {}

    val windows =
        BrowserWindows(true) { kind, value ->
            val step = value["step"]!!.jsonPrimitive.content
            asked += "$kind.$step"
            onAsk(step)
            answer(step, value)
        }

    private fun answer(
        step: String,
        value: JsonObject,
    ): JsonElement =
        buildJsonObject {
            when (step) {
                "open" -> put("ok", opens)
                "page" -> {
                    put("open", open)
                    put("origin", origin)
                    put("loading", loading)
                }
                "cookies" ->
                    putJsonArray("cookies") {
                        repeat((value["urls"] as JsonArray).size) { add(cookie) }
                    }
                "source" -> put("html", html)
                "clear" -> cookie = ""
            }
        }

    fun runtime(folder: File) = BrowserRuntime(File(folder, "kcef"), File(folder, "profile"), { OkHttpClient() }, windows)
}

class SignInBrowserStandinTest {
    @get:Rule
    val temp = TemporaryFolder()

    @After
    fun forget() {
        YouTube.authState = PlaybackAuthState()
    }

    @Test
    fun waitsForTheSignInCookieAndReadsThePagesSettings() =
        runTest {
            val window = PretendWindow()
            window.cookie = "PREF=x"
            var looks = 0
            window.onAsk = { if (it == "page" && ++looks == 3) window.cookie = "SAPISID=made-up" }

            val browser = SignInBrowser.open(window.runtime(temp.root))
            val captured = browser.awaitSignIn()

            assertEquals("SAPISID=made-up", captured.cookie)
            assertEquals("made-up-visitor", captured.visitorData)
            assertEquals("made-up-id||", captured.dataSyncId)
            assertTrue("never prints the cookie", "made-up" !in captured.toString())
            browser.close()
            browser.close()
            assertEquals(1, window.asked.count { it == "signin.close" })
        }

    @Test
    fun givesUpOnThePageAfterTenLooksAndReadsNoSettingsThen() =
        runTest {
            val window = PretendWindow()
            window.origin = "https://accounts.google.com"
            window.cookie = "SAPISID=made-up"

            val captured = SignInBrowser.open(window.runtime(temp.root)).awaitSignIn()

            assertNull(captured.visitorData)
            assertEquals(11, window.asked.count { it == "signin.page" } - 1)
            assertTrue("signin.source" !in window.asked)
        }

    @Test
    fun aBrowserThatStopsOrDoesNotStartFails() =
        runTest {
            val window = PretendWindow()
            window.opens = false
            val refused = runCatching { SignInBrowser.open(window.runtime(temp.root)) }.exceptionOrNull()
            assertEquals(BrowserInstallException.Reason.START_FAILED, (refused as BrowserInstallException).reason)
            assertEquals("signin.close", window.asked.last())

            window.opens = true
            window.open = false
            val browser = SignInBrowser.open(window.runtime(temp.root))
            val stopped = runCatching { browser.awaitSignIn() }.exceptionOrNull()
            assertEquals(BrowserInstallException.Reason.START_FAILED, (stopped as BrowserInstallException).reason)
        }

    @Test
    fun takesSpotifysCookies() =
        runTest {
            val window = PretendWindow()
            window.origin = "https://open.spotify.com"
            window.cookie = "sp_dc=made-up-dc; sp_key=made-up-key"
            val browser = SignInBrowser.open(window.runtime(temp.root), SPOTIFY_LOGIN_URL)
            val cookies = browser.awaitSpotifySignIn()
            assertEquals("made-up-dc", cookies.spDc)
            assertEquals("made-up-key", cookies.spKey)
        }

    @Test
    fun givesTheAppsProxyToTheBrowser() {
        assertEquals(JsonNull, proxyValue(null))
        val socks = proxyValue(ProxyConfig(Proxy.Type.SOCKS, "::1", 1080, "u", "p")).jsonObject
        assertEquals("socks5://[::1]:1080", socks["server"]!!.jsonPrimitive.content)
        assertEquals("u", socks["user"]!!.jsonPrimitive.content)
        val bad = runCatching { proxyValue(ProxyConfig(Proxy.Type.HTTP, "a b", 80)) }
        assertTrue(bad.isFailure)
    }

    @Test
    fun signsInTwiceAndSignsOutAndLeavesTheBrowserEmpty() =
        runBlocking {
            val window = PretendWindow()
            val api =
                object : AccountApi {
                    override suspend fun dataSyncId(): Result<String> =
                        Result.success(YouTube.authState.cookie.orEmpty().substringAfter('=') + "||")

                    override suspend fun accountInfo(): Result<AccountInfo> =
                        Result.success(AccountInfo(YouTube.authState.cookie.orEmpty().substringAfter('='), null, null, null))
                }
            val settings = SettingsStore(File(temp.root, "settings.preferences_pb"))
            val session = YouTubeSession(settings, Locale.US, AccountStore(File(temp.root, "accounts")), api) { Result.success("visitor") }
            val signIn = SignInController(session, window.runtime(temp.root))

            suspend fun signInAs(who: String) {
                window.asked.clear()
                window.onAsk = { if (it == "page") window.cookie = "SAPISID=$who" }
                signIn.signInWithBrowser()
                withTimeout(30_000) { session.accountState.first { (it as? AccountState.SignedIn)?.profile?.name == who } }
                withTimeout(30_000) { signIn.state.first { it == SignInController.State.Idle } }
                // The browser starts empty and is left empty.
                assertEquals("signin.clear", window.asked.first())
                assertEquals("signin.clear", window.asked.last())
                assertEquals("", window.cookie)
            }

            signInAs("first")
            signInAs("second")
            assertEquals(2, session.savedAccounts.value.size)

            window.asked.clear()
            signIn.signOut()
            withTimeout(30_000) { session.accountState.first { it == AccountState.SignedOut } }
            withTimeout(30_000) { while ("signin.clear" !in window.asked) kotlinx.coroutines.delay(20) }
            assertEquals(1, session.savedAccounts.value.size)
            signIn.close()
            settings.close()
        }
}

class BotGuardStandinTest {
    /** YouTube's two answers, made up, in place of the internet. */
    private val http =
        OkHttpClient
            .Builder()
            .addInterceptor { chain ->
                val body =
                    if (chain.request().url.encodedPath.endsWith("/Create")) {
                        """[["msg",["interpreter()"],null,"hash","UHJvZ3JhbQ==","globalName",null,"blob"]]"""
                    } else {
                        """["AQID",3600]"""
                    }
                Response
                    .Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }.build()

    /** A made-up token page: it answers each script with the message the real one would send. */
    private class PretendPage {
        val said = Channel<String>(Channel.UNLIMITED)
        val asked = mutableListOf<String>()
        val closed = CompletableDeferred<Unit>()
        var script = ""

        val windows =
            BrowserWindows(true) { _, value ->
                val step = value["step"]!!.jsonPrimitive.content
                synchronized(asked) { asked += step }
                when (step) {
                    "open" -> {
                        script = value["script"]!!.jsonPrimitive.content
                        said.trySend("""["pageLoaded","made-up agent"]""")
                        ok()
                    }
                    "run" -> {
                        run(value["script"]!!.jsonPrimitive.content)
                        ok()
                    }
                    "next" -> {
                        val message = said.receive()
                        buildJsonObject { putJsonArray("messages") { add(message) } }
                    }
                    else -> {
                        closed.complete(Unit)
                        ok()
                    }
                }
            }

        private fun ok() = buildJsonObject { put("ok", true) }

        private fun run(script: String) {
            when {
                "runBotGuard(data)" in script -> said.trySend("""["botguardReady","made-up response"]""")
                "createPoTokenMinter(" in script -> said.trySend("""["minterReady"]""")
                "obtainPoToken(" in script -> {
                    val id = script.substringAfter("onMintOk(\"").substringBefore('"')
                    said.trySend("""["mintOk","$id","1,2,3"]""")
                }
            }
        }
    }

    @Test
    fun runsTheStepsAndMintsWithThePagesMessages() =
        runBlocking {
            val page = PretendPage()
            val engine =
                withTimeout(10_000) {
                    BotGuardEngine.start(page.windows, BotGuardKeys("made-up-key", "made-up-request"), http, "PAGE();", clock = { 0 })
                }
            assertTrue("the browser's own sender is used", page.script.startsWith("yumaSend = function"))
            assertTrue(page.script.endsWith("PAGE();"))
            assertEquals(3_600_000L - 600_000L, engine.expiresAtMs)
            assertEquals("AQID", withTimeout(10_000) { engine.mint("made-up-video") })
            engine.close()
            withTimeout(10_000) { page.closed.await() }
            val after = runCatching { engine.mint("made-up-video") }.exceptionOrNull()
            assertTrue(after is IllegalStateException)
        }

    @Test
    fun aPageThatStopsEndsEverythingWaiting() =
        runBlocking {
            val windows =
                BrowserWindows(true) { _, value ->
                    when (value["step"]!!.jsonPrimitive.content) {
                        "next" -> buildJsonObject { put("gone", "the page stopped") }
                        else -> buildJsonObject { put("ok", true) }
                    }
                }
            val failed =
                runCatching {
                    withTimeout(10_000) { BotGuardEngine.start(windows, BotGuardKeys("k", "r"), http, "PAGE();") }
                }.exceptionOrNull()
            assertTrue(failed is PoTokenException)
            assertEquals("BotGuard page stopped: the page stopped", failed!!.message)
        }
}

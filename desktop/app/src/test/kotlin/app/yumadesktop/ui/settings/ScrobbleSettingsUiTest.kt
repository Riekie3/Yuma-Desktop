/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.scrobble.ListenBrainzClient
import app.yumadesktop.scrobble.ScrobbleAccountStore
import app.yumadesktop.scrobble.ScrobbleServices
import app.yumadesktop.settings.EnableLastFMScrobblingKey
import app.yumadesktop.settings.LastFMUseNowPlaying
import app.yumadesktop.settings.ListenBrainzEnabledKey
import app.yumadesktop.settings.ScrobbleDelayPercentKey
import app.yumadesktop.settings.ScrobbleDelaySecondsKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.net.URLDecoder

/** Tasks 7.1 and 7.2: the Last.fm and ListenBrainz parts of Settings, with a made-up Last.fm and ListenBrainz. */
@OptIn(ExperimentalTestApi::class)
class ScrobbleSettingsUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val methodsAsked = mutableListOf<String>()
    private var sessionAnswer = """{"session":{"name":"listener","key":"sk-1","subscriber":0}}"""
    private var tokenIsValid = false
    private val server: HttpServer =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { handle(it) }
            start()
        }
    private val base = "http://127.0.0.1:${server.address.port}/"

    private fun handle(exchange: HttpExchange) {
        val body = exchange.requestBody.readBytes().decodeToString()
        val method =
            body
                .split('&')
                .firstOrNull { it.startsWith("method=") }
                ?.substringAfter('=')
                ?.let { URLDecoder.decode(it, "UTF-8") }
        val answer =
            when {
                exchange.requestURI.path == "/1/validate-token" ->
                    if (tokenIsValid) """{"valid":true,"user_name":"lb_listener"}""" else """{"valid":false}"""
                method == "auth.getToken" -> """{"token":"tok-1"}"""
                method == "auth.getSession" -> sessionAnswer
                else -> "{}"
            }
        synchronized(methodsAsked) { methodsAsked += method ?: exchange.requestURI.path }
        val bytes = answer.toByteArray()
        exchange.responseHeaders.add("Content-Type", "application/json")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
        exchange.close()
    }

    private val settings by lazy { SettingsStore(File(temp.root, "s.preferences_pb")) }
    private val services by lazy {
        ScrobbleServices(
            ScrobbleAccountStore(File(temp.root, "accounts"), ReverseBox),
            ListenBrainzClient(OkHttpClient(), base),
            lastFmEndpoint = "${base}2.0/",
        )
    }

    private object ReverseBox : app.yumadesktop.account.SecretBox {
        override fun seal(plain: ByteArray) = plain.reversedArray()

        override fun open(sealed: ByteArray) = sealed.reversedArray()
    }

    private class RecordingLinks : UriHandler {
        val opened = mutableListOf<String>()

        override fun openUri(uri: String) {
            opened += uri
        }
    }

    @After
    fun tearDown() {
        server.stop(0)
        runBlocking { settings.close() }
    }

    private fun ComposeUiTest.waitForTag(tag: String) = waitUntil(tag, 10_000) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.openIntegrations(links: UriHandler) {
        val navigator = Navigator().apply { navigate(Screen.Settings) }
        setContent {
            CompositionLocalProvider(LocalUriHandler provides links) {
                AppContent(ThemeSettings(), navigator, settings = settings, scrobbling = services)
            }
        }
        waitForTag("settings-page-integrations")
        onNodeWithTag("settings-page-integrations").performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.type(
        tag: String,
        text: String,
    ) {
        onNodeWithTag(tag).performScrollTo().performClick()
        onNodeWithTag(tag).performTextInput(text)
    }

    private fun <T> saved(block: suspend (SettingsStore) -> T): T = runBlocking { block(settings) }

    @Test
    fun lastFmFromKeysToConnectedAndBack() =
        runDesktopComposeUiTest(width = 1000, height = 900) {
            val links = RecordingLinks()
            openIntegrations(links)

            // Without keys there is nothing to connect with.
            waitForTag("lastfm-key")
            onNodeWithTag("lastfm-connect").performScrollTo().assertIsNotEnabled()
            onNodeWithTag("lastfm-save-keys").assertIsNotEnabled()

            type("lastfm-key", "my-api-key")
            type("lastfm-secret", "my-secret")
            onNodeWithTag("lastfm-save-keys").performScrollTo().assertIsEnabled().performClick()
            waitForTag("lastfm-note-keys_saved")
            onNodeWithTag("lastfm-connect").performScrollTo().assertIsEnabled().performClick()

            // The Last.fm page is opened in the browser, with the key and the token, never the secret.
            waitUntil("browser opened", 10_000) { links.opened.isNotEmpty() }
            val url = links.opened.single()
            assertTrue(url, url.startsWith("https://www.last.fm/api/auth/"))
            assertTrue(url, "api_key=my-api-key" in url && "token=tok-1" in url)
            assertFalse(url, "my-secret" in url)

            // Pressed before the user allowed it: Last.fm says no, and the button stays.
            sessionAnswer = """{"error":14,"message":"Unauthorized Token - This token has not been authorized"}"""
            waitForTag("lastfm-finish")
            onNodeWithTag("lastfm-finish").performScrollTo().performClick()
            waitForTag("lastfm-note-not_allowed")

            sessionAnswer = """{"session":{"name":"listener","key":"sk-1","subscriber":0}}"""
            onNodeWithTag("lastfm-finish").performScrollTo().performClick()
            waitForTag("lastfm-connected")
            onNodeWithTag("lastfm-connected").assertTextContains("listener", substring = true)
            // Connecting switches scrobbling on, so the first song already counts.
            waitUntil("scrobbling on", 10_000) { saved { it.get(EnableLastFMScrobblingKey) } == true }

            // Now playing can only be asked for while scrobbling is on.
            onNodeWithTag("setting-lastfm-now-playing").performScrollTo().assertIsEnabled().performClick()
            waitUntil("now playing on", 10_000) { saved { it.get(LastFMUseNowPlaying) } == true }

            onNodeWithTag("setting-lastfm-scrobbling").performScrollTo().performClick()
            waitUntil("scrobbling off", 10_000) { saved { it.get(EnableLastFMScrobblingKey) } == false }
            onNodeWithTag("setting-lastfm-now-playing").assertIsNotEnabled()

            onNodeWithTag("lastfm-disconnect").performScrollTo().performClick()
            waitForTag("lastfm-key")
            assertFalse(services.accounts.value.lastFmConnected)
        }

    @Test
    fun aWrongLastFmKeyIsExplained() =
        runDesktopComposeUiTest(width = 1000, height = 900) {
            val links = RecordingLinks()
            openIntegrations(links)
            waitForTag("lastfm-key")
            type("lastfm-key", "k")
            type("lastfm-secret", "s")
            onNodeWithTag("lastfm-save-keys").performScrollTo().performClick()
            waitForTag("lastfm-note-keys_saved")
            // Last.fm refuses the token request itself.
            server.removeContext("/")
            server.createContext("/") { exchange ->
                exchange.requestBody.readBytes()
                val bytes = """{"error":10,"message":"Invalid API key - You must be granted a valid key by last.fm"}""".toByteArray()
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
                exchange.close()
            }
            onNodeWithTag("lastfm-connect").performScrollTo().performClick()
            waitForTag("lastfm-note-bad_key")
            assertTrue(links.opened.isEmpty())
        }

    @Test
    fun listenBrainzChecksTheTokenThenSendsListens() =
        runDesktopComposeUiTest(width = 1000, height = 900) {
            openIntegrations(RecordingLinks())
            waitForTag("listenbrainz-token")
            onNodeWithTag("listenbrainz-connect").performScrollTo().assertIsNotEnabled()

            type("listenbrainz-token", "wrong-token")
            onNodeWithTag("listenbrainz-connect").performScrollTo().assertIsEnabled().performClick()
            waitForTag("listenbrainz-note-invalid")
            assertFalse(services.accounts.value.listenBrainzConnected)

            tokenIsValid = true
            onNodeWithTag("listenbrainz-connect").performScrollTo().performClick()
            waitForTag("listenbrainz-connected")
            onNodeWithTag("listenbrainz-connected").assertTextContains("lb_listener", substring = true)
            waitUntil("listenbrainz on", 10_000) { saved { it.get(ListenBrainzEnabledKey) } == true }
            assertTrue(services.accounts.value.listenBrainzConnected)

            onNodeWithTag("listenbrainz-disconnect").performScrollTo().performClick()
            waitForTag("listenbrainz-token")
            assertFalse(services.accounts.value.listenBrainzConnected)
        }

    @Test
    fun theRulesAreSavedWithUpstreamsNames() =
        runDesktopComposeUiTest(width = 1000, height = 900) {
            openIntegrations(RecordingLinks())
            waitForTag("setting-scrobble-percent-80")
            // Nothing chosen yet: upstream's defaults are lit.
            assertNull(saved { it.get(ScrobbleDelayPercentKey) })
            onNodeWithTag("setting-scrobble-percent-80").performScrollTo().performClick()
            waitUntil("percent saved", 10_000) { saved { it.get(ScrobbleDelayPercentKey) } == 0.8f }
            onNodeWithTag("setting-scrobble-delay-240").performScrollTo().performClick()
            waitUntil("seconds saved", 10_000) { saved { it.get(ScrobbleDelaySecondsKey) } == 240 }
            assertEquals(0.8f, saved { it.get(ScrobbleDelayPercentKey) })
        }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.scrobble

import app.yumadesktop.account.SecretBox
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.MessageDigest

/**
 * Tasks 7.1 and 7.2 against a made-up Last.fm and ListenBrainz on this computer (no real
 * account, key or token): what is asked, how it is signed, and what is saved.
 */
class ScrobbleServicesTest {
    @get:Rule
    val temp = TemporaryFolder()

    /** A "seal" that is easy to tell from the content: reversed bytes. */
    private object ReverseBox : SecretBox {
        override fun seal(plain: ByteArray) = plain.reversedArray()

        override fun open(sealed: ByteArray) = sealed.reversedArray()
    }

    private class Request(
        val path: String,
        val authorization: String?,
        val form: Map<String, String>,
        val json: JsonObject?,
        val method: String,
    )

    private val requests = mutableListOf<Request>()

    /** The next answers, by what is asked: Last.fm by its `method`, ListenBrainz by path. */
    private val answers = mutableMapOf<String, Pair<Int, String>>()
    private val server: HttpServer =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange -> handle(exchange) }
            start()
        }
    private val base = "http://127.0.0.1:${server.address.port}/"

    private fun handle(exchange: HttpExchange) {
        val body = exchange.requestBody.readBytes().decodeToString()
        val isJson = exchange.requestHeaders.getFirst("Content-Type")?.startsWith("application/json") == true
        val form =
            if (isJson || body.isEmpty()) {
                emptyMap()
            } else {
                body.split('&').associate {
                    URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
                }
            }
        val json = if (isJson) Json.parseToJsonElement(body).jsonObject else null
        val request =
            Request(exchange.requestURI.path, exchange.requestHeaders.getFirst("Authorization"), form, json, exchange.requestMethod)
        synchronized(requests) { requests += request }
        val key = form["method"] ?: request.path
        val (status, text) = answers[key] ?: (200 to "{}")
        val bytes = text.toByteArray()
        exchange.responseHeaders.add("Content-Type", "application/json")
        exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
        exchange.close()
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    private fun store() = ScrobbleAccountStore(File(temp.root, "accounts"), ReverseBox)

    private fun services(store: ScrobbleAccountStore? = store()) =
        ScrobbleServices(store, ListenBrainzClient(OkHttpClient(), base), lastFmEndpoint = "${base}2.0/")

    private val play = ScrobblePlay("Some Artist", "Some Song", "Some Album", 215, 1_700_000_000L)

    private fun requestsFor(method: String) = synchronized(requests) { requests.filter { it.form["method"] == method } }

    // ---- the saved accounts ----

    @Test
    fun accountsAreSavedEncryptedAndComeBackAfterARestart() =
        runBlocking {
            val first = services()
            first.load()
            first.saveLastFmKeys(" my-api-key ", "my-secret-value")
            val file = File(temp.root, "accounts/scrobbling.dat")
            assertTrue(file.isFile)
            // Not readable as text: no key or secret in the file.
            val text = file.readBytes().decodeToString()
            assertFalse("my-api-key" in text || "my-secret-value" in text)

            val second = services()
            second.load()
            assertEquals("my-api-key", second.accounts.value.lastFmKey)
            assertEquals("my-secret-value", second.accounts.value.lastFmSecret)
        }

    @Test
    fun aFileThatCannotBeOpenedIsSetAsideAndTheAccountsStartEmpty() {
        val folder = File(temp.root, "accounts").apply { mkdirs() }
        File(folder, "scrobbling.dat").writeText("not a real file")
        val loaded = store().load()
        assertEquals(ScrobbleAccounts(), loaded)
        assertTrue(File(folder, "scrobbling.dat.unreadable").isFile)
        assertFalse(File(folder, "scrobbling.dat").exists())
    }

    @Test
    fun savingNothingRemovesTheFile() {
        val store = store()
        store.save(ScrobbleAccounts(lastFmKey = "k", lastFmSecret = "s"))
        assertTrue(File(temp.root, "accounts/scrobbling.dat").isFile)
        store.save(ScrobbleAccounts())
        assertFalse(File(temp.root, "accounts/scrobbling.dat").exists())
    }

    @Test
    fun printingTheAccountsShowsNoSecret() {
        val shown =
            ScrobbleAccounts("the-key", "the-secret", "the-session", "the-user", "the-token", "lb-user").toString() +
                LastFmSignIn("https://example.org/auth?token=the-token", "the-token")
        for (secret in listOf("the-key", "the-secret", "the-session", "the-token", "the-user", "lb-user")) {
            assertFalse("$secret was printed", secret in shown)
        }
    }

    // ---- Last.fm ----

    @Test
    fun signInTakesTheTokenToTheAuthPageThenTradesItForASession() =
        runBlocking {
            answers["auth.getToken"] = 200 to """{"token":"tok123"}"""
            answers["auth.getSession"] = 200 to """{"session":{"name":"listener","key":"sk-abc","subscriber":0}}"""
            val services = services()
            services.load()
            services.saveLastFmKeys("api-key-1", "secret-1")

            val signIn = services.startLastFmSignIn().getOrThrow()
            assertTrue(signIn.url, signIn.url.startsWith("https://www.last.fm/api/auth/"))
            assertTrue(signIn.url, "api_key=api-key-1" in signIn.url && "token=tok123" in signIn.url)
            assertFalse("the secret is never in the address", "secret-1" in signIn.url)
            assertFalse(services.accounts.value.lastFmConnected)

            val name = services.finishLastFmSignIn(signIn).getOrThrow()
            assertEquals("listener", name)
            assertTrue(services.accounts.value.lastFmConnected)
            val tokenRequest = requestsFor("auth.getToken").single()
            assertEquals("api-key-1", tokenRequest.form["api_key"])
            assertEquals("tok123", requestsFor("auth.getSession").single().form["token"])

            // After a restart the session is still there.
            val again = services()
            again.load()
            assertTrue(again.accounts.value.lastFmConnected)
            assertEquals("listener", again.accounts.value.lastFmUser)
        }

    @Test
    fun everyRequestIsSignedWithTheSecret() =
        runBlocking {
            answers["auth.getToken"] = 200 to """{"token":"t"}"""
            val services = services()
            services.load()
            services.saveLastFmKeys("k", "the-secret")
            services.startLastFmSignIn().getOrThrow()

            val form = requestsFor("auth.getToken").single().form
            val expected =
                MessageDigest
                    .getInstance("MD5")
                    .digest(("api_key" + "k" + "method" + "auth.getToken" + "the-secret").toByteArray())
                    .joinToString("") { "%02x".format(it) }
            assertEquals(expected, form["api_sig"])
            assertFalse("the secret itself is never sent", form.values.any { it == "the-secret" })
        }

    @Test
    fun aTokenNotAllowedYetOrAWrongKeyIsReportedWithLastFmsOwnNumber() =
        runBlocking {
            answers["auth.getToken"] = 200 to """{"token":"t"}"""
            answers["auth.getSession"] = 200 to """{"error":14,"message":"Unauthorized Token - This token has not been authorized"}"""
            val services = services()
            services.load()
            services.saveLastFmKeys("k", "s")
            val signIn = services.startLastFmSignIn().getOrThrow()
            val error = services.finishLastFmSignIn(signIn).exceptionOrNull()
            assertEquals(14, (error as LastFmProblem).code)
            assertFalse(services.accounts.value.lastFmConnected)

            answers["auth.getToken"] = 200 to """{"error":10,"message":"Invalid API key - You must be granted a valid key by last.fm"}"""
            assertEquals(10, (services.startLastFmSignIn().exceptionOrNull() as LastFmProblem).code)
        }

    @Test
    fun withoutKeysNothingIsAskedFor() =
        runBlocking {
            val services = services()
            services.load()
            assertNotNull(services.startLastFmSignIn().exceptionOrNull())
            assertTrue(synchronized(requests) { requests.isEmpty() })
        }

    @Test
    fun aScrobbleCarriesTheSongTheStartTimeAndTheSession() =
        runBlocking {
            signedInToLastFm()
            answers["track.scrobble"] = 200 to """{"scrobbles":{"@attr":{"accepted":1,"ignored":0}}}"""
            answers["track.updateNowPlaying"] = 200 to """{"nowplaying":{}}"""
            val services = services()
            services.load()

            services.lastFmScrobble(play)
            val sent = requestsFor("track.scrobble").single().form
            assertEquals("Some Artist", sent["artist[0]"])
            assertEquals("Some Song", sent["track[0]"])
            assertEquals("Some Album", sent["album[0]"])
            assertEquals("1700000000", sent["timestamp[0]"])
            assertEquals("215", sent["duration[0]"])
            assertEquals("sk-saved", sent["sk"])
            assertNotNull(sent["api_sig"])

            services.lastFmNowPlaying(play)
            val now = requestsFor("track.updateNowPlaying").single().form
            assertEquals("Some Song", now["track"])
            assertNull("now playing has no start time", now["timestamp"])
        }

    @Test
    fun aScrobbleLastFmRefusesIsAnError() =
        runBlocking {
            signedInToLastFm()
            answers["track.scrobble"] = 200 to """{"error":9,"message":"Invalid session key - Please re-authenticate"}"""
            val services = services()
            services.load()
            try {
                services.lastFmScrobble(play)
                fail("expected an error")
            } catch (error: Exception) {
                assertTrue(error.javaClass.simpleName, error is moe.rukamori.archivetune.lastfm.LastFM.LastFmException)
            }
        }

    @Test
    fun notSignedInNothingIsSent() =
        runBlocking {
            val services = services()
            services.load()
            assertFalse(LastFmTarget(services).scrobbles(ScrobbleSettings(lastFm = true)))
            try {
                services.lastFmScrobble(play)
                fail("expected an error")
            } catch (_: IllegalStateException) {
            }
            assertTrue(synchronized(requests) { requests.isEmpty() })
        }

    @Test
    fun signingOutForgetsTheSessionButKeepsTheKeys() =
        runBlocking {
            signedInToLastFm()
            val services = services()
            services.load()
            assertTrue(services.accounts.value.lastFmConnected)
            services.lastFmSignOut()
            assertFalse(services.accounts.value.lastFmConnected)
            assertTrue(services.accounts.value.lastFmConfigured)
            val again = services()
            again.load()
            assertFalse(again.accounts.value.lastFmConnected)
        }

    @Test
    fun newKeysEndTheOldSignIn() =
        runBlocking {
            signedInToLastFm()
            val services = services()
            services.load()
            services.saveLastFmKeys("api-saved", "secret-saved") // the same: kept
            assertTrue(services.accounts.value.lastFmConnected)
            services.saveLastFmKeys("another-key", "secret-saved")
            assertFalse(services.accounts.value.lastFmConnected)
        }

    private fun signedInToLastFm() {
        store().save(ScrobbleAccounts("api-saved", "secret-saved", "sk-saved", "listener"))
    }

    // ---- ListenBrainz ----

    @Test
    fun theTokenIsCheckedWithListenBrainzBeforeItIsSaved() =
        runBlocking {
            answers["/1/validate-token"] = 200 to """{"code":200,"message":"Token valid.","valid":true,"user_name":"lb_listener"}"""
            val services = services()
            services.load()
            assertEquals("lb_listener", services.connectListenBrainz("  lb-token-1 ").getOrThrow())
            assertTrue(services.accounts.value.listenBrainzConnected)
            assertEquals("lb_listener", services.accounts.value.listenBrainzUser)

            val check = synchronized(requests) { requests.single { it.path == "/1/validate-token" } }
            assertEquals("Token lb-token-1", check.authorization)
            assertFalse("the token is not in the address", "lb-token-1" in check.path)

            val again = services()
            again.load()
            assertTrue(again.accounts.value.listenBrainzConnected)
        }

    @Test
    fun aTokenListenBrainzDoesNotKnowIsNotSaved() =
        runBlocking {
            answers["/1/validate-token"] = 200 to """{"code":200,"message":"Token invalid.","valid":false}"""
            val services = services()
            services.load()
            val error = services.connectListenBrainz("wrong").exceptionOrNull()
            assertTrue(error is ListenBrainzException)
            assertFalse(services.accounts.value.listenBrainzConnected)
            assertFalse(File(temp.root, "accounts/scrobbling.dat").exists())

            answers["/1/validate-token"] = 401 to """{"code":401,"error":"Invalid authorization token."}"""
            assertEquals(401, (services.connectListenBrainz("wrong").exceptionOrNull() as ListenBrainzException).status)
        }

    @Test
    fun aListenCarriesTheSongAndTheStartTimeAndNowPlayingDoesNot() =
        runBlocking {
            store().save(ScrobbleAccounts(listenBrainzToken = "lb-token-2", listenBrainzUser = "lb_listener"))
            answers["/1/submit-listens"] = 200 to """{"status":"ok"}"""
            val services = services()
            services.load()

            services.listenBrainzListen(play)
            services.listenBrainzNowPlaying(play)
            val sent = synchronized(requests) { requests.filter { it.path == "/1/submit-listens" } }
            assertEquals(2, sent.size)
            for (one in sent) {
                assertEquals("POST", one.method)
                assertEquals("Token lb-token-2", one.authorization)
            }

            val single = sent[0].json!!
            assertEquals("single", single["listen_type"]!!.jsonPrimitive.content)
            val listen = single["payload"]!!.jsonArray.single().jsonObject
            assertEquals("1700000000", listen["listened_at"]!!.jsonPrimitive.content)
            val meta = listen["track_metadata"]!!.jsonObject
            assertEquals("Some Artist", meta["artist_name"]!!.jsonPrimitive.content)
            assertEquals("Some Song", meta["track_name"]!!.jsonPrimitive.content)
            assertEquals("Some Album", meta["release_name"]!!.jsonPrimitive.content)
            assertEquals("215000", meta["additional_info"]!!.jsonObject["duration_ms"]!!.jsonPrimitive.content)

            val playing = sent[1].json!!
            assertEquals("playing_now", playing["listen_type"]!!.jsonPrimitive.content)
            assertNull("playing_now has no listened_at", playing["payload"]!!.jsonArray.single().jsonObject["listened_at"])
        }

    @Test
    fun aListenWithQuotesAndUnicodeIsEscapedProperly() =
        runBlocking {
            store().save(ScrobbleAccounts(listenBrainzToken = "t", listenBrainzUser = "u"))
            val services = services()
            services.load()
            services.listenBrainzListen(play.copy(title = "He said \"hi\"\nあいう", artist = "A \\ B", album = null))
            val meta =
                synchronized(requests) { requests.single { it.path == "/1/submit-listens" } }
                    .json!!["payload"]!!.jsonArray.single().jsonObject["track_metadata"]!!.jsonObject
            assertEquals("He said \"hi\"\nあいう", meta["track_name"]!!.jsonPrimitive.content)
            assertEquals("A \\ B", meta["artist_name"]!!.jsonPrimitive.content)
            assertNull(meta["release_name"])
        }

    @Test
    fun aListenListenBrainzRefusesIsAnError() =
        runBlocking {
            store().save(ScrobbleAccounts(listenBrainzToken = "t", listenBrainzUser = "u"))
            answers["/1/submit-listens"] = 400 to """{"code":400,"error":"bad"}"""
            val services = services()
            services.load()
            try {
                services.listenBrainzListen(play)
                fail("expected an error")
            } catch (error: ListenBrainzException) {
                assertEquals(400, error.status)
            }
        }

    @Test
    fun targetsKnowWhenTheyAreReady() =
        runBlocking {
            store().save(ScrobbleAccounts("k", "s", "sk", "u", "t", "lb"))
            val services = services()
            services.load()
            val lastFm = LastFmTarget(services)
            val listenBrainz = ListenBrainzTarget(services)

            val off = ScrobbleSettings()
            assertFalse(lastFm.scrobbles(off) || listenBrainz.scrobbles(off))

            val on = ScrobbleSettings(lastFm = true, lastFmNowPlaying = false, listenBrainz = true)
            assertTrue(lastFm.scrobbles(on))
            assertFalse(lastFm.sendsNowPlaying(on))
            assertTrue(lastFm.sendsNowPlaying(on.copy(lastFmNowPlaying = true)))
            assertTrue(listenBrainz.scrobbles(on))
            assertTrue("ListenBrainz always hears what is playing", listenBrainz.sendsNowPlaying(on))
        }
}

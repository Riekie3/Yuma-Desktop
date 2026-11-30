/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.potoken

import app.yumadesktop.stream.StreamResolver
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import moe.rukamori.archivetune.innertube.PlaybackAuthState
import moe.rukamori.archivetune.innertube.models.YouTubeClient
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

/** Made-up data only: no real token, key or challenge is in these tests (rule 2). */
class ChallengeParserTest {
    @Test
    fun readsAPlainChallenge() {
        val raw = """[["msg",["interpreter()"],["https://example.com/vm.js"],"hash","UHJvZ3JhbQ==","globalName",null,"blob"]]"""
        val parsed = Json.parseToJsonElement(parseCreateChallenge(raw)).jsonObject
        assertEquals("UHJvZ3JhbQ==", parsed["program"]!!.jsonPrimitive.content)
        assertEquals("globalName", parsed["globalName"]!!.jsonPrimitive.content)
        val interpreter = parsed["interpreterJavascript"]!!.jsonObject
        assertEquals("interpreter()", interpreter["privateDoNotAccessOrElseSafeScriptWrappedValue"]!!.jsonPrimitive.content)
        assertEquals(
            "https://example.com/vm.js",
            interpreter["privateDoNotAccessOrElseTrustedResourceUrlWrappedValue"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun descramblesAScrambledChallenge() {
        val inner = """["msg",null,null,"hash","prog","name"]""".toByteArray()
        val scrambled = Base64.getEncoder().encodeToString(ByteArray(inner.size) { (inner[it] - 97).toByte() })
        val parsed = Json.parseToJsonElement(parseCreateChallenge("""[null,"$scrambled"]""")).jsonObject
        assertEquals("prog", parsed["program"]!!.jsonPrimitive.content)
        assertEquals("name", parsed["globalName"]!!.jsonPrimitive.content)
        val interpreter = parsed["interpreterJavascript"]!!.jsonObject
        assertEquals(JsonNull, interpreter["privateDoNotAccessOrElseSafeScriptWrappedValue"])
    }

    @Test
    fun readsTheIntegrityTokenAndItsLifetime() {
        assertEquals("new Uint8Array([1,2,3])" to 3600L, parseIntegrityToken("""["AQID",3600]"""))
        // YouTube's URL-safe alphabet, with '.' as padding.
        assertEquals("new Uint8Array([251,255])" to 60L, parseIntegrityToken("""["-_8.",60]"""))
    }

    @Test
    fun convertsIdentifiersAndTokens() {
        assertEquals("new Uint8Array([97,98,226,130,172])", stringToJsUint8Array("ab€"))
        assertEquals("-_8B", commaSeparatedBytesToBase64("251, 255,1"))
    }

    @Test
    fun onlyASyntaxErrorMeansTheBrowserIsBroken() {
        assertTrue(classifyJsError("SyntaxError: Unexpected token") is BrokenBrowserException)
        assertTrue(classifyJsError("TypeError: x is not a function") is PoTokenException)
    }

    @Test
    fun tokensAreNotPrinted() {
        assertFalse(PoTokenResult("player-secret", "session-secret").toString().contains("secret"))
    }
}

class BotGuardPageTest {
    @Test
    fun thePortedPagesScriptsRunInOrder() {
        val script = BotGuardEngine.loadPageScript()
        assertFalse(script.contains("<script"))
        val bridge = script.indexOf("var BotGuardBridge")
        val upstream = script.indexOf("function runBotGuard")
        val loaded = script.indexOf("BotGuardBridge.onPageLoaded();")
        assertTrue(bridge in 0 until upstream)
        assertTrue(upstream < loaded)
        assertTrue(script.contains("async function obtainPoToken"))
        assertEquals("a\n;\nb", BotGuardEngine.pageScripts("<html><script>a</script><p></p><script>b</script></html>"))
    }

    @Test
    fun readsThePagesMessagesFromBridgeAddresses() {
        val url = BotGuardEngine.BRIDGE_URL + "%5B%22mintOk%22%2C%221%22%2C%221%2C2%2C3%22%5D"
        assertEquals("""["mintOk","1","1,2,3"]""", BotGuardEngine.bridgeMessage(url))
        assertNull(BotGuardEngine.bridgeMessage("https://www.youtube.com/favicon.ico"))
    }
}

class PoTokenKeysTest {
    @get:Rule
    val temp = TemporaryFolder()

    // Built at run time, so nothing in git looks like a real key.
    private val apiKey = "AI" + "za" + "TestOnly_".repeat(4).take(35)

    private fun playerScript(
        webKey: String,
        api: String = apiKey,
    ) = """var x=1;Xeb=function(a){var b=TO(a.experiments,"html5_web_po_request_key");return b?b:g.SG(a)?"FakeOtherKey0000001":"$webKey"};""" +
        """f=function(){c["X-Goog-Api-Key"]="$api";return c};"""

    @Test
    fun findsTheWebPlayersKeys() {
        assertEquals(BotGuardKeys("FakeWebKey000000001", apiKey), findBotGuardKeys(playerScript("FakeWebKey000000001")))
        // An older form with one key only.
        val single = """("html5_web_po_request_key");return b?b:"FakeOnlyKey00000001"};c["X-Goog-Api-Key"]="$apiKey""""
        assertEquals(BotGuardKeys("FakeOnlyKey00000001", apiKey), findBotGuardKeys(single))
        assertNull(findBotGuardKeys("var nothing = 1;"))
        assertNull(findBotGuardKeys(playerScript("FakeWebKey000000001", api = "notakey")))
    }

    @Test
    fun keysComeFromTheCurrentPlayerAndAreKept() {
        var playerId = "abcd1234"
        val asked = mutableListOf<String>()
        val http =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    val url = chain.request().url.toString()
                    asked += url.substringAfter("youtube.com/").substringBefore('/')
                    val body =
                        when {
                            url.endsWith("/iframe_api") -> """var scriptUrl = 'https:\/\/www.youtube.com\/s\/player\/$playerId\/www-widgetapi.vflset\/www-widgetapi.js';"""
                            url.contains("/s/player/$playerId/") -> playerScript("Key_$playerId" + "_000")
                            else -> "not found"
                        }
                    Response
                        .Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody())
                        .build()
                }.build()
        var now = 1_000_000L
        val file = File(temp.root, "keys.json")
        runBlocking {
            val keys = PoTokenKeys(file, { now }) { http }
            assertEquals("Key_abcd1234_000", keys.get().requestKey)
            assertEquals(listOf("iframe_api", "s"), asked)
            keys.get()
            assertEquals(2, asked.size) // kept in memory

            asked.clear()
            assertEquals("Key_abcd1234_000", PoTokenKeys(file, { now }) { http }.get().requestKey)
            assertEquals(emptyList<String>(), asked) // kept in the file

            now += 7 * 60 * 60 * 1000L // later: the player id is checked again
            keys.get()
            assertEquals(listOf("iframe_api"), asked)

            asked.clear()
            playerId = "efgh5678"
            now += 7 * 60 * 60 * 1000L
            assertEquals("Key_efgh5678_000", keys.get().requestKey)
            assertEquals(listOf("iframe_api", "s"), asked)
        }
        assertTrue(file.readText().contains("Key_efgh5678_000")) // public values, saved as they are
    }
}

private class FakeGuard(
    val number: Int,
    override var expiresAtMs: Long,
    private val factory: FakeFactory,
) : BotGuard {
    val minted = mutableListOf<String>()
    var closed = false

    override suspend fun mint(identifier: String): String {
        if (identifier in factory.hangFor(number)) awaitCancellation()
        if (identifier in factory.failFor(number)) throw PoTokenException("made-up failure")
        minted += identifier
        return "$number:$identifier"
    }

    override fun close() {
        closed = true
    }
}

private class FakeFactory(
    var clock: () -> Long,
) : BotGuardFactory {
    override var isAvailable = true
    val made = mutableListOf<FakeGuard>()
    var failFor: (Int) -> Set<String> = { emptySet() }
    var hangFor: (Int) -> Set<String> = { emptySet() }
    var createError: Exception? = null

    override suspend fun create(): BotGuard {
        createError?.let { throw it }
        delay(100) // starting takes a moment
        return FakeGuard(made.size + 1, clock() + 60 * 60 * 1000L, this).also { made += it }
    }
}

class PoTokenGeneratorTest {
    private var now = 0L
    private val factory = FakeFactory { now }

    private fun generator(idleMs: Long = 60_000) = PoTokenGenerator(factory, { now }, idleReleaseMs = idleMs)

    @Test
    fun sessionTokenOnceAndPlayerTokensPerVideoAreKept() =
        runTest {
            val tokens = generator()
            assertEquals(PoTokenResult("1:v1", "1:visitor"), tokens.mintToken("v1", "visitor"))
            assertEquals(PoTokenResult("1:v1", "1:visitor"), tokens.mintToken("v1", "visitor"))
            assertEquals(PoTokenResult("1:v2", "1:visitor"), tokens.mintToken("v2", "visitor"))
            assertEquals(1, factory.made.size)
            assertEquals(listOf("visitor", "v1", "v2"), factory.made[0].minted)
            assertTrue(tokens.isRunning)
            tokens.close()
        }

    @Test
    fun anotherVisitorOrAnExpiredBotGuardStartsANewOne() =
        runTest {
            val tokens = generator()
            tokens.mintToken("v1", "visitor-a")
            assertEquals(PoTokenResult("2:v1", "2:visitor-b"), tokens.mintToken("v1", "visitor-b"))
            assertTrue(factory.made[0].closed)
            now += 61 * 60 * 1000L
            assertEquals(PoTokenResult("3:v1", "3:visitor-b"), tokens.mintToken("v1", "visitor-b"))
            assertTrue(factory.made[1].closed)
            tokens.close()
            assertTrue(factory.made[2].closed)
        }

    @Test
    fun noBrowserOrNoVisitorMeansNoToken() =
        runTest {
            val tokens = generator()
            assertNull(tokens.mintToken("v1", " "))
            factory.isAvailable = false
            assertFalse(tokens.isAvailable)
            assertNull(tokens.mintToken("v1", "visitor"))
            assertEquals(0, factory.made.size)
            tokens.close()
        }

    @Test
    fun tooSlowGivesNoTokenAndClosesTheBotGuard() =
        runTest {
            factory.hangFor = { setOf("slow") }
            val tokens = generator()
            tokens.mintToken("v1", "visitor")
            assertNull(tokens.mintToken("slow", "visitor")) // after the 5 s limit (test time)
            assertTrue(factory.made[0].closed)
            assertFalse(tokens.isRunning)
            assertEquals(PoTokenResult("2:v1", "2:visitor"), tokens.mintToken("v1", "visitor"))
            tokens.close()
        }

    @Test
    fun aBrokenBrowserStopsTokensForTheRun() =
        runTest {
            factory.createError = BrokenBrowserException("SyntaxError: made up")
            val tokens = generator()
            assertNull(tokens.mintToken("v1", "visitor"))
            assertFalse(tokens.isAvailable)
            factory.createError = null
            assertNull(tokens.mintToken("v1", "visitor"))
            assertEquals(0, factory.made.size)
            tokens.close()
        }

    @Test
    fun aFailedMintOnAnOlderBotGuardTriesANewOne() =
        runTest {
            factory.failFor = { if (it == 1) setOf("v2") else emptySet() }
            val tokens = generator()
            tokens.mintToken("v1", "visitor")
            assertEquals(PoTokenResult("2:v2", "2:visitor"), tokens.mintToken("v2", "visitor"))
            assertTrue(factory.made[0].closed)
            // On a new one, a failure is final for that song.
            factory.failFor = { setOf("v3") }
            assertNull(tokens.mintToken("v3", "visitor"))
            tokens.close()
        }

    @Test
    fun anIdlePageIsLetGo() =
        runBlocking {
            val tokens = generator(idleMs = 100)
            tokens.mintToken("v1", "visitor")
            assertTrue(tokens.isRunning)
            delay(600)
            assertFalse(tokens.isRunning)
            assertTrue(factory.made[0].closed)
            tokens.close()
        }
}

class PoTokenRulesTest {
    private val signedIn =
        PlaybackAuthState(cookie = "SAPISID=fake; SID=fake", visitorData = "fake-visitor", dataSyncId = "fake-account").normalized()
    private val signedOut = PlaybackAuthState(visitorData = "fake-visitor")

    @Test
    fun onlyWebAndTvClientsGetTokensAsOnAndroid() {
        val off = PoTokenSettings()
        val on = PoTokenSettings(webClientPoTokenEnabled = true)
        assertTrue(wantsPoToken(YouTubeClient.WEB_REMIX, signedIn = true, off))
        assertFalse(wantsPoToken(YouTubeClient.WEB_REMIX, signedIn = false, off))
        assertTrue(wantsPoToken(YouTubeClient.WEB_REMIX, signedIn = false, on))
        assertFalse(wantsPoToken(YouTubeClient.TVHTML5, signedIn = true, off))
        assertTrue(wantsPoToken(YouTubeClient.TVHTML5, signedIn = true, on))
        assertTrue(wantsPoToken(YouTubeClient.WEB, signedIn = false, on))
        for (client in listOf(YouTubeClient.VISIONOS, YouTubeClient.ANDROID_MUSIC, YouTubeClient.IOS)) {
            assertFalse(wantsPoToken(client, signedIn = true, on))
        }
    }

    @Test
    fun tokensAreForTheVisitorAndVisitorDataLeavesTheCookieOff() =
        runTest {
            val factory = FakeFactory { 0L }
            val generator = PoTokenGenerator(factory, { 0L })
            var chosen = PoTokenSettings()
            val source = GeneratorPoTokenSource(generator) { chosen }

            assertNull(source.planFor("v1", YouTubeClient.VISIONOS, signedIn))
            assertNull(source.planFor("v1", YouTubeClient.WEB_REMIX, signedOut))
            val plan = source.planFor("v1", YouTubeClient.WEB_REMIX, signedIn)!!
            assertEquals(PoTokenResult("1:v1", "1:fake-visitor"), plan.tokens)
            assertFalse(plan.withoutCookie)

            chosen = PoTokenSettings(useVisitorData = true)
            assertTrue(source.planFor("v1", YouTubeClient.WEB_REMIX, signedIn)!!.withoutCookie)
            generator.close()
        }

    @Test
    fun aRequestsTokensStayOnThatRequest() {
        val withTokens = StreamResolver.tokenAuth(signedIn, "fake-player", "fake-session", withoutCookie = false)
        assertEquals("fake-player", withTokens.resolvePlayerPoToken(YouTubeClient.WEB_REMIX))
        assertEquals("fake-session", withTokens.resolveGvsPoToken(YouTubeClient.WEB_REMIX))
        assertNull(withTokens.resolveGvsPoToken(YouTubeClient.VISIONOS))
        assertTrue(withTokens.hasPlaybackLoginContext)
        assertNotEquals(signedIn.fingerprint, withTokens.fingerprint)
        // The shared state is not changed.
        assertNull(signedIn.resolveGvsPoToken(YouTubeClient.WEB_REMIX))

        val visitorOnly = StreamResolver.tokenAuth(signedIn, "fake-player", "fake-session", withoutCookie = true)
        assertNull(visitorOnly.cookie)
        assertFalse(visitorOnly.hasPlaybackLoginContext)
        assertEquals("fake-visitor", visitorOnly.visitorData)
        assertEquals("fake-session", visitorOnly.resolveGvsPoToken(YouTubeClient.WEB_REMIX))
    }
}

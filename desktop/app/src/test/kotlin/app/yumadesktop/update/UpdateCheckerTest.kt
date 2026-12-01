/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.update

import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.UpdateCheckEnabledKey
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress

/** Task 7.5: when the app tells about a newer release, with a made-up list of releases (runs offline). */
class UpdateCheckerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val settings by lazy { SettingsStore(File(temp.root, "settings.preferences_pb")) }
    private var now = 1_000_000_000L
    private var tags = listOf("v0.3.0")
    private var fails = false
    private var asked = 0
    private val api =
        UpdateApi {
            asked++
            if (fails) throw IOException("offline")
            tags
        }
    private val checkers = mutableListOf<UpdateChecker>()

    private fun checker(version: String? = "0.3.0") = UpdateChecker(api, settings, version, clock = { now }).also { checkers += it }

    @After
    fun tearDown() {
        checkers.forEach { it.close() }
        runBlocking { settings.close() }
    }

    private fun v(text: String) = AppVersion.parse(text)!!

    @Test
    fun versionsCompareTheWayReleasesAreNumbered() {
        assertTrue(v("v0.4.0") > v("0.3.0"))
        assertTrue(v("0.10.0") > v("0.9.9"))
        assertTrue(v("1.0.0") > v("0.99.99"))
        assertEquals(v("v1.2.3"), v("1.2.3"))
        assertEquals(v("1.2"), v("1.2.0"))
        // A release candidate comes before its release, and rc.2 before rc.10.
        assertTrue(v("1.0.0") > v("1.0.0-rc.1"))
        assertTrue(v("1.0.0-rc.10") > v("1.0.0-rc.2"))
        assertTrue(v("1.0.1-beta") > v("1.0.0"))
        assertEquals("0.4.0", ReleaseInfo("v0.4.0").version)
    }

    @Test
    fun textThatIsNotAVersionIsIgnored() {
        for (text in listOf("", "latest", "nightly-2026", "v", "1.2.3.4", "../../etc", "1.0.0 <script>")) {
            assertNull(text, AppVersion.parse(text))
        }
    }

    @Test
    fun aHigherTagShowsAndOpensItsOwnReleasePage() =
        runBlocking {
            tags = listOf("v0.3.0", "v0.4.0", "v0.2.0")
            val updates = checker()
            updates.checkOnStart().join()
            val found = updates.available.value
            assertNotNull(found)
            assertEquals("v0.4.0", found!!.tag)
            assertEquals("https://github.com/Riekie3/Yuma-Desktop/releases/tag/v0.4.0", found.pageUrl)
        }

    @Test
    fun theSameOrAnOlderVersionShowsNothing() =
        runBlocking {
            tags = listOf("v0.3.0", "v0.1.0", "junk")
            val updates = checker()
            updates.checkOnStart().join()
            assertNull(updates.available.value)
            assertEquals(1, asked)
        }

    @Test
    fun asksOnlyOnceADay() =
        runBlocking {
            tags = listOf("v0.4.0")
            checker().checkOnStart().join()
            assertEquals(1, asked)

            // Started again a few hours later: no new question, but the find still shows.
            now += 5 * 3_600_000L
            tags = listOf("v0.9.0")
            val again = checker()
            again.checkOnStart().join()
            assertEquals(1, asked)
            assertEquals("v0.4.0", again.available.value?.tag)

            // A day later it asks again, and learns about the newer one.
            now += 20 * 3_600_000L
            val nextDay = checker()
            nextDay.checkOnStart().join()
            assertEquals(2, asked)
            assertEquals("v0.9.0", nextDay.available.value?.tag)
        }

    @Test
    fun aFailedCheckIsNotCountedSoTheNextStartTriesAgain() =
        runBlocking {
            fails = true
            val first = checker()
            first.checkOnStart().join()
            assertNull(first.available.value)
            assertEquals(1, asked)

            fails = false
            tags = listOf("v0.4.0")
            val second = checker()
            second.checkOnStart().join()
            assertEquals(2, asked)
            assertEquals("v0.4.0", second.available.value?.tag)
        }

    @Test
    fun switchedOffNothingIsAsked() =
        runBlocking {
            settings.set(UpdateCheckEnabledKey, false)
            tags = listOf("v0.4.0")
            val updates = checker()
            updates.checkOnStart().join()
            assertEquals(0, asked)
            assertNull(updates.available.value)
        }

    @Test
    fun aTestRunWithoutAVersionAsksNothing() =
        runBlocking {
            tags = listOf("v0.4.0")
            val updates = checker(version = null)
            updates.checkOnStart().join()
            assertEquals(0, asked)
            assertNull(updates.available.value)
        }

    @Test
    fun dismissHidesThatReleaseButNotANewerOne() =
        runBlocking {
            tags = listOf("v0.4.0")
            val updates = checker()
            updates.checkOnStart().join()
            updates.dismiss()?.join()
            assertNull(updates.available.value)

            // Started again the same day: still dismissed.
            val sameDay = checker()
            sameDay.checkOnStart().join()
            assertNull(sameDay.available.value)

            // The next day, with a still newer release: shown again.
            now += 25 * 3_600_000L
            tags = listOf("v0.4.0", "v0.5.0")
            val nextDay = checker()
            nextDay.checkOnStart().join()
            assertEquals("v0.5.0", nextDay.available.value?.tag)
        }

    @Test
    fun checkNowAsksAtOnceWhateverTheTime() =
        runBlocking {
            tags = listOf("v0.3.0")
            val updates = checker()
            updates.checkOnStart().join()
            assertEquals(UpdateCheck.UpToDate, updates.checkNow())
            tags = listOf("v0.3.1")
            val result = updates.checkNow()
            assertEquals(3, asked)
            assertEquals(UpdateCheck.Newer(ReleaseInfo("v0.3.1")), result)
            assertEquals("v0.3.1", updates.available.value?.tag)
            fails = true
            assertEquals(UpdateCheck.Failed, updates.checkNow())
        }

    @Test
    fun gitHubAnswerIsReadAndDraftsAreLeftOut() =
        runBlocking {
            var userAgent: String? = null
            val server =
                HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                    createContext("/releases") { exchange ->
                        userAgent = exchange.requestHeaders.getFirst("User-Agent")
                        val body =
                            """[{"tag_name":"v0.5.0","draft":true,"html_url":"https://evil.example/x"},
                               {"tag_name":"v0.4.0","draft":false,"prerelease":true,"html_url":"https://evil.example/y"},
                               {"tag_name":"v0.3.0","draft":false,"unknown":[1,2]}]"""
                        val bytes = body.toByteArray()
                        exchange.sendResponseHeaders(200, bytes.size.toLong())
                        exchange.responseBody.use { it.write(bytes) }
                    }
                    createContext("/broken") { exchange ->
                        exchange.sendResponseHeaders(403, -1)
                        exchange.close()
                    }
                    start()
                }
            try {
                val base = "http://127.0.0.1:${server.address.port}"
                val client = OkHttpClient()
                assertEquals(listOf("v0.4.0", "v0.3.0"), GitHubUpdateApi(client, "$base/releases").releaseTags())
                assertEquals("YumaDesktop", userAgent)

                // The page to open comes from the tag, not from the address GitHub sent along.
                val updates = UpdateChecker(GitHubUpdateApi(client, "$base/releases"), settings, "0.3.0", clock = { now }).also { checkers += it }
                updates.checkOnStart().join()
                assertEquals("https://github.com/Riekie3/Yuma-Desktop/releases/tag/v0.4.0", updates.available.value?.pageUrl)

                var failed = false
                try {
                    GitHubUpdateApi(client, "$base/broken").releaseTags()
                } catch (_: IOException) {
                    failed = true
                }
                assertTrue(failed)
            } finally {
                server.stop(0)
            }
        }
}

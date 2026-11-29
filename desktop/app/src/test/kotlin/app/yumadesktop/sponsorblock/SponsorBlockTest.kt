/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.sponsorblock

import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.SponsorBlockApiUrlKey
import app.yumadesktop.settings.SponsorBlockCategoriesKey
import app.yumadesktop.settings.SponsorBlockEnabledKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Task 2.8: what is asked of SponsorBlock and which parts of the answer are used. */
class SponsorBlockTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val requests = CopyOnWriteArrayList<String>()
    private var code = 200
    private var body = "[]"

    /** Answers every request itself, so nothing leaves the computer. */
    private val repository =
        SponsorBlockRepository(
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    requests += chain.request().url.toString()
                    Response
                        .Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message("test")
                        .body(body.toResponseBody())
                        .build()
                }.build(),
        )

    private val video = "sOnqjkJTMaA"

    private fun segment(
        start: Double,
        end: Double,
        category: String = "music_offtopic",
        action: String = "skip",
    ) = """{"segment":[$start,$end],"category":"$category","actionType":"$action","UUID":"x"}"""

    private fun answer(vararg segments: String) {
        body =
            """[{"videoID":"AAAAAAAAAAA","segments":[${segment(1.0, 2.0)}]},
            |{"videoID":"$video","segments":[${segments.joinToString(",")}]}]
            """.trimMargin()
    }

    private fun lookup(settings: SponsorBlockSettings = SponsorBlockSettings.Default) =
        runBlocking { repository.segmentsToSkip(video, settings) }

    @Test
    fun keepsOnlyChosenSkipsInOrderAndJoinsOverlaps() {
        answer(
            segment(50.0, 60.0),
            segment(0.0, 12.5),
            segment(10.0, 20.0),
            segment(30.0, 40.0, category = "sponsor"), // not chosen
            segment(70.0, 80.0, action = "mute"), // not a skip
            segment(90.0, 90.05), // too short
            segment(100.0, 95.0), // backwards
        )
        assertEquals(listOf(SponsorBlockSegment(0, 20_000), SponsorBlockSegment(50_000, 60_000)), lookup())
    }

    @Test
    fun sendsOnlyAHashPrefixAndCachesTheAnswer() {
        answer(segment(0.0, 5.0))
        lookup()
        lookup()
        assertEquals("asked once", 1, requests.size)
        val url = requests.single()
        assertTrue(url, url.startsWith("https://sponsor.ajay.app/api/skipSegments/${SponsorBlockRepository.hashPrefix(video)}?"))
        assertTrue("the video id is not sent", video !in url)
        assertTrue(url, "categories=%5B%22music_offtopic%22%5D" in url)
        assertEquals(4, SponsorBlockRepository.hashPrefix(video).length)
    }

    @Test
    fun nothingMarkedOrSwitchedOffMeansNothingToSkip() {
        code = 404
        assertTrue(lookup().isEmpty())
        requests.clear()
        assertTrue(lookup(SponsorBlockSettings.Default.copy(enabled = false)).isEmpty())
        assertTrue(lookup(SponsorBlockSettings.Default.copy(categories = emptySet())).isEmpty())
        assertTrue(runBlocking { repository.segmentsToSkip("local-file", SponsorBlockSettings.Default) }.isEmpty())
        assertTrue("no request was made", requests.isEmpty())
    }

    @Test(expected = SponsorBlockApiException::class)
    fun aServerErrorIsReported() {
        code = 500
        lookup()
    }

    @Test
    fun settingsDefaultToNonMusicOnlyAndFollowWhatIsSaved() =
        runBlocking {
            val store = SettingsStore(File(temp.root, "s.preferences_pb"))
            try {
                val first = store.sponsorBlockSettings().first()
                assertTrue(first.enabled)
                assertEquals(setOf(SponsorBlockCategory.MUSIC_OFF_TOPIC), first.categories)
                assertEquals(DEFAULT_SPONSOR_BLOCK_API_URL, first.apiUrl)
                store.set(SponsorBlockEnabledKey, false)
                store.set(SponsorBlockCategoriesKey, setOf("intro", "unknown"))
                store.set(SponsorBlockApiUrlKey, "http://not-secure.test")
                val saved = store.sponsorBlockSettings().first()
                assertEquals(false, saved.enabled)
                assertEquals(setOf(SponsorBlockCategory.INTRO), saved.categories)
                assertEquals("an unsafe address is not used", DEFAULT_SPONSOR_BLOCK_API_URL, saved.apiUrl)
            } finally {
                store.close()
            }
        }

    @Test
    fun onlyPlainHttpsAddressesAreAccepted() {
        assertEquals("https://sb.test/api", normalizeSponsorBlockApiUrl(" https://sb.test/api/ "))
        assertNull(normalizeSponsorBlockApiUrl("http://sb.test"))
        assertNull(normalizeSponsorBlockApiUrl("https://user:pw@sb.test"))
        assertNull(normalizeSponsorBlockApiUrl("https://sb.test?x=1"))
    }
}

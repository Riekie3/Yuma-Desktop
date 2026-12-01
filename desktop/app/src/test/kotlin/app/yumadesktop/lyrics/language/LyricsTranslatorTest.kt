/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.lyrics.language

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/** Task 6.5: the translator, against stand-in answers (nothing leaves the computer). */
class LyricsTranslatorTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val asked = CopyOnWriteArrayList<Request>()

    /** The host asked, to the answer's code and body. */
    private var answer: (Request) -> Pair<Int, String> = { 500 to "" }

    private val client =
        OkHttpClient
            .Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                asked += request
                val (code, body) = answer(request)
                Response
                    .Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("test")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }.build()

    private val translator by lazy { LyricsTranslator(client, temp.root) }

    private fun translate(
        lines: List<String>,
        key: String = "song",
    ) = runBlocking { translator.translate(lines, "en", key) }

    private fun hosts() = asked.map { it.url.host }

    private fun google(text: String) = """[[["${text.replace("\n", "\\n")}","x",null,null]],null,"es"]"""

    @Test
    fun unisonIsAskedFirstAndTheAnswerIsKept() {
        answer = { 200 to """{"lines":[{"needsTranslation":true,"translation":"Hello"},{"needsTranslation":false}]}""" }
        val expected = mapOf(0 to "Hello", 2 to "OK")
        assertEquals(expected, translate(listOf("Hola", "", "OK")))
        assertEquals(listOf("unison.betterlyrics.org"), hosts())

        assertEquals(expected, translate(listOf("Hola", "", "OK")))
        assertEquals("from the saved copy", 1, asked.size)
    }

    @Test
    fun googleTranslatesWhatUnisonCannot() {
        answer = { request ->
            if (request.url.host.startsWith("unison")) 500 to "" else 200 to google("One\n\n;\n\nTwo")
        }
        assertEquals(mapOf(0 to "One", 1 to "Two"), translate(listOf("Uno", "Dos")))
        assertEquals(listOf("unison.betterlyrics.org", "translate.googleapis.com"), hosts())
        assertEquals("en", asked.last().url.queryParameter("tl"))
    }

    @Test
    fun aBatchThatComesBackWrongIsAskedLineByLine() {
        answer = { request ->
            val words = request.url.queryParameter("q")
            when {
                request.url.host.startsWith("unison") -> 500 to ""
                words!!.contains(";") -> 200 to google("all in one")
                else -> 200 to google("$words!")
            }
        }
        assertEquals(mapOf(0 to "Uno!", 1 to "Dos!"), translate(listOf("Uno", "Dos")))
    }

    @Test
    fun theSecondGoogleAddressIsTriedAfterAFailure() {
        answer = { request ->
            if (request.url.host == "clients5.google.com") 200 to google("One") else 500 to ""
        }
        assertEquals(mapOf(0 to "One"), translate(listOf("Uno")))
        assertEquals("clients5.google.com", hosts().last())
    }

    @Test
    fun tooManyRequestsStopsThere() {
        answer = { request -> if (request.url.host.startsWith("unison")) 500 to "" else 429 to "" }
        assertThrows(TranslatorBusyException::class.java) { translate(listOf("Uno", "Dos")) }
        assertEquals(listOf("unison.betterlyrics.org", "translate.googleapis.com"), hosts())
    }

    @Test
    fun nothingToTranslateAsksNobody() {
        assertTrue(translate(listOf("", "  ")).isEmpty())
        assertTrue(asked.isEmpty())
    }

    @Test
    fun languagesAreNamedAsOnAndroid() {
        assertEquals("zh-CN", LyricsTranslator.resolveTargetLanguageCode("CHINESE_SIMPLIFIED"))
        assertEquals("ms", LyricsTranslator.resolveTargetLanguageCode("MALAY"))
        assertEquals("pt-BR", LyricsTranslator.resolveTargetLanguageCode("pt_br"))
        assertEquals("zh-TW", systemLanguageCode(Locale.forLanguageTag("zh-Hant-HK")))
        assertEquals("id", systemLanguageCode(Locale.forLanguageTag("id-ID")))
        assertEquals("en", systemLanguageCode(Locale.forLanguageTag("en-MY")))
        val languages = translatorLanguages()
        assertTrue("${languages.size}", languages.size > 100)
        languages.forEach { (code, _) -> LyricsTranslator.resolveTargetLanguageCode(code) }
    }
}

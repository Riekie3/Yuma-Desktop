/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/lyrics/language/LyricsTranslator.kt @ 525b6cf
 */
package app.yumadesktop.lyrics.language

import app.yumadesktop.platform.Log
import app.yumadesktop.ui.language.AppLanguages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.Locale

// YUMA-DESKTOP: takes the lines of the lyrics as they are shown (Android rebuilds the whole file),
// uses the app's own connection and kotlinx.serialization, and stops at "too many requests".

private const val TAG = "lyrics"

/** Google answered "too many requests". Nothing else is tried: no way around such a limit. */
class TranslatorBusyException : IOException("Google Translate HTTP 429")

/**
 * Translates lyrics without an AI service: Unison first, Google Translate for what it leaves
 * (task 6.5). Finished translations are kept in [cacheDir].
 */
class LyricsTranslator(
    private val calls: Call.Factory,
    private val cacheDir: File?,
) {
    private data class Segment(
        val id: Int,
        val text: String,
    )

    /**
     * [lines] in [targetLanguage], by place in the list; empty lines get nothing. A line that needs
     * no translation comes back as it was. Throws [IOException] when it cannot be done.
     */
    suspend fun translate(
        lines: List<String>,
        targetLanguage: String,
        cacheKey: String,
    ): Map<Int, String> =
        withContext(Dispatchers.IO) {
            val segments =
                lines.mapIndexedNotNull { index, text -> text.trim().takeIf { it.isNotEmpty() }?.let { Segment(index, it) } }
            if (segments.isEmpty()) return@withContext emptyMap()

            val target = resolveTargetLanguageCode(targetLanguage)
            val cacheFile = resolveCacheFile(cacheKey, target)
            if (cacheFile != null) {
                readCachedTranslations(cacheFile, segments)?.let { return@withContext it }
            }

            val translated = mutableMapOf<Int, String>()
            try {
                translated.putAll(translateBatchViaUnison(segments, target))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.i(TAG, "Unison could not translate (${e.javaClass.simpleName}), asking Google")
            }

            segments.filterNot { it.id in translated }.chunkedForTranslator().forEach { batch ->
                ensureActive()
                translateBatchViaGoogle(batch, target, translated)
            }

            if (cacheFile != null && translated.size == segments.size) {
                writeCachedTranslations(cacheFile, segments, translated)
            }
            translated
        }

    private fun translateBatchViaUnison(
        segments: List<Segment>,
        targetIso: String,
    ): Map<Int, String> {
        val payload =
            buildJsonObject {
                put("lines", JsonArray(segments.map { JsonPrimitive(it.text) }))
                put("to", JsonPrimitive(targetIso))
            }.toString()

        val request =
            Request
                .Builder()
                .url(UNISON_URL)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

        calls.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Unison HTTP ${response.code}")
            val json = Json.parseToJsonElement(response.body.string()) as? JsonObject
            val lines = json?.get("lines") as? JsonArray ?: throw IOException("Unison missing lines array")

            val result = mutableMapOf<Int, String>()
            for (i in 0 until minOf(segments.size, lines.size)) {
                val item = lines[i] as? JsonObject ?: continue
                val needsTranslation = (item["needsTranslation"] as? JsonPrimitive)?.booleanOrNull ?: true
                if (!needsTranslation) {
                    result[segments[i].id] = segments[i].text
                } else {
                    val translation = (item["translation"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    if (translation.isNotEmpty()) result[segments[i].id] = translation
                }
            }
            return result
        }
    }

    private fun translateBatchViaGoogle(
        batch: List<Segment>,
        targetIso: String,
        out: MutableMap<Int, String>,
    ) {
        fun single(segment: Segment) {
            val translation = translateViaGoogle(segment.text, targetIso).trim()
            if (translation.isNotEmpty()) out[segment.id] = translation
        }

        if (batch.size == 1) {
            single(batch[0])
            return
        }

        val joined = batch.joinToString(separator = BATCH_SEPARATOR) { it.text }
        val parts = splitTranslatedBatch(translateViaGoogle(joined, targetIso), batch.size)
        if (parts == null) {
            batch.forEach(::single)
        } else {
            batch.forEachIndexed { index, segment ->
                val translation = parts[index].trim()
                if (translation.isNotEmpty()) out[segment.id] = translation
            }
        }
    }

    private fun splitTranslatedBatch(
        translated: String,
        expectedSize: Int,
    ): List<String>? {
        val exact = translated.split(BATCH_SEPARATOR)
        if (exact.size == expectedSize) return exact

        val newlineSplit = translated.lines().filter { it.isNotBlank() }
        if (newlineSplit.size == expectedSize) return newlineSplit

        return null
    }

    private fun translateViaGoogle(
        text: String,
        targetIso: String,
    ): String =
        try {
            executeGoogleTranslateRequest(GOOGLE_PRIMARY_URL, "gtx", text, targetIso)
        } catch (e: TranslatorBusyException) {
            throw e
        } catch (e: Exception) {
            executeGoogleTranslateRequest(GOOGLE_FALLBACK_URL, "dict-chrome-ex", text, targetIso)
        }

    private fun executeGoogleTranslateRequest(
        baseUrl: String,
        clientParam: String,
        text: String,
        targetIso: String,
    ): String {
        val url =
            baseUrl
                .toHttpUrl()
                .newBuilder()
                .addQueryParameter("client", clientParam)
                .addQueryParameter("sl", "auto")
                .addQueryParameter("tl", targetIso)
                .addQueryParameter("dt", "t")
                .addQueryParameter("q", text)
                .build()

        calls.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
            if (response.code == 429) throw TranslatorBusyException()
            if (!response.isSuccessful) throw IOException("Google Translate HTTP ${response.code}")
            val root = Json.parseToJsonElement(response.body.string()) as? JsonArray
            val sentences =
                root?.firstOrNull() as? JsonArray ?: throw IOException("Malformed Google Translate response")
            return sentences.joinToString("") { part ->
                ((part as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.contentOrNull.orEmpty()
            }
        }
    }

    private fun resolveCacheFile(
        cacheKey: String,
        targetIso: String,
    ): File? {
        if (cacheDir == null || cacheKey.isBlank()) return null
        val safeKey = cacheKey.replace(SAFE_CACHE_KEY_REGEX, "_")
        return File(File(cacheDir, "lyrics_translations"), "${safeKey}_$targetIso.json")
    }

    private fun readCachedTranslations(
        cacheFile: File,
        segments: List<Segment>,
    ): Map<Int, String>? {
        if (!cacheFile.exists()) return null
        return try {
            val json = Json.parseToJsonElement(cacheFile.readText()) as? JsonObject
            val lines = json?.get("lines") as? JsonArray ?: return null
            if (lines.size != segments.size) return null
            segments.indices.associate { i ->
                val translated = (lines[i] as? JsonPrimitive)?.contentOrNull
                if (translated.isNullOrBlank()) return null
                segments[i].id to translated
            }
        } catch (e: Exception) {
            cacheFile.delete()
            null
        }
    }

    private fun writeCachedTranslations(
        cacheFile: File,
        segments: List<Segment>,
        translations: Map<Int, String>,
    ) {
        runCatching {
            cacheFile.parentFile?.mkdirs()
            val lines = JsonArray(segments.map { JsonPrimitive(translations[it.id] ?: it.text) })
            cacheFile.writeText(buildJsonObject { put("lines", lines) }.toString())
        }
    }

    private fun List<Segment>.chunkedForTranslator(): List<List<Segment>> {
        val chunks = ArrayList<List<Segment>>()
        val current = ArrayList<Segment>()
        var currentChars = 0

        forEach { segment ->
            val nextSize = currentChars + segment.text.length
            if (current.isNotEmpty() && (current.size >= MAX_BATCH_ITEMS || nextSize > MAX_BATCH_CHARS)) {
                chunks.add(current.toList())
                current.clear()
                currentChars = 0
            }
            current.add(segment)
            currentChars += segment.text.length
        }

        if (current.isNotEmpty()) chunks.add(current.toList())
        return chunks
    }

    companion object {
        private const val UNISON_URL = "https://unison.betterlyrics.org/translate"
        private const val GOOGLE_PRIMARY_URL = "https://translate.googleapis.com/translate_a/single"
        private const val GOOGLE_FALLBACK_URL = "https://clients5.google.com/translate_a/single"

        private const val MAX_BATCH_ITEMS = 50
        private const val MAX_BATCH_CHARS = 4000
        private const val BATCH_SEPARATOR = "\n\n;\n\n"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val SAFE_CACHE_KEY_REGEX = Regex("[^a-zA-Z0-9._-]")

        private val LEGACY_LANGUAGE_MAP: Map<String, String> = mapOf(
            "AFRIKAANS" to "af",
            "ALBANIAN" to "sq",
            "AMHARIC" to "am",
            "ARABIC" to "ar",
            "ARMENIAN" to "hy",
            "ASSAMESE" to "as",
            "AZERBAIJANI" to "az",
            "BASQUE" to "eu",
            "BELARUSIAN" to "be",
            "BENGALI" to "bn",
            "BOSNIAN" to "bs",
            "BULGARIAN" to "bg",
            "BURMESE" to "my",
            "MYANMAR" to "my",
            "CATALAN" to "ca",
            "CEBUANO" to "ceb",
            "CHINESE" to "zh-CN",
            "CHINESE_SIMPLIFIED" to "zh-CN",
            "CHINESE_TRADITIONAL" to "zh-TW",
            "CORSICAN" to "co",
            "CROATIAN" to "hr",
            "CZECH" to "cs",
            "DANISH" to "da",
            "DUTCH" to "nl",
            "ENGLISH" to "en",
            "ESPERANTO" to "eo",
            "ESTONIAN" to "et",
            "FILIPINO" to "tl",
            "TAGALOG" to "tl",
            "FINNISH" to "fi",
            "FRENCH" to "fr",
            "FRISIAN" to "fy",
            "GALICIAN" to "gl",
            "GEORGIAN" to "ka",
            "GERMAN" to "de",
            "GREEK" to "el",
            "GUJARATI" to "gu",
            "HAITIAN_CREOLE" to "ht",
            "HAUSA" to "ha",
            "HAWAIIAN" to "haw",
            "HEBREW" to "he",
            "HINDI" to "hi",
            "HMONG" to "hmn",
            "HUNGARIAN" to "hu",
            "ICELANDIC" to "is",
            "IGBO" to "ig",
            "INDONESIAN" to "id",
            "IRISH" to "ga",
            "ITALIAN" to "it",
            "JAPANESE" to "ja",
            "JAVANESE" to "jv",
            "KANNADA" to "kn",
            "KAZAKH" to "kk",
            "KHMER" to "km",
            "KINYARWANDA" to "rw",
            "KOREAN" to "ko",
            "KURDISH" to "ku",
            "KURDISH_KURMANJI" to "ku",
            "KYRGYZ" to "ky",
            "LAO" to "lo",
            "LATIN" to "la",
            "LATVIAN" to "lv",
            "LITHUANIAN" to "lt",
            "LUXEMBOURGISH" to "lb",
            "MACEDONIAN" to "mk",
            "MALAGASY" to "mg",
            "MALAY" to "ms",
            "MALAYALAM" to "ml",
            "MALTESE" to "mt",
            "MAORI" to "mi",
            "MARATHI" to "mr",
            "MONGOLIAN" to "mn",
            "NEPALI" to "ne",
            "NORWEGIAN" to "no",
            "NYANJA" to "ny",
            "NYANJA_CHICHEWA" to "ny",
            "ODIA" to "or",
            "ODIA_ORIYA" to "or",
            "PASHTO" to "ps",
            "PERSIAN" to "fa",
            "POLISH" to "pl",
            "PORTUGUESE" to "pt",
            "PUNJABI" to "pa",
            "ROMANIAN" to "ro",
            "RUSSIAN" to "ru",
            "SAMOAN" to "sm",
            "SCOTS_GAELIC" to "gd",
            "SERBIAN" to "sr",
            "SESOTHO" to "st",
            "SHONA" to "sn",
            "SINDHI" to "sd",
            "SINHALA" to "si",
            "SLOVAK" to "sk",
            "SLOVENIAN" to "sl",
            "SOMALI" to "so",
            "SPANISH" to "es",
            "SUNDANESE" to "su",
            "SWAHILI" to "sw",
            "SWEDISH" to "sv",
            "TAJIK" to "tg",
            "TAMIL" to "ta",
            "TATAR" to "tt",
            "TELUGU" to "te",
            "THAI" to "th",
            "TURKISH" to "tr",
            "TURKMEN" to "tk",
            "UKRAINIAN" to "uk",
            "URDU" to "ur",
            "UIGHUR" to "ug",
            "UYGHUR" to "ug",
            "UZBEK" to "uz",
            "VIETNAMESE" to "vi",
            "WELSH" to "cy",
            "XHOSA" to "xh",
            "YIDDISH" to "yi",
            "YORUBA" to "yo",
            "ZULU" to "zu",
        )

        fun resolveTargetLanguageCode(targetLanguage: String): String {
            val trimmed = targetLanguage.trim()
            if (trimmed.isEmpty()) {
                throw IllegalArgumentException("Unsupported language code: $targetLanguage")
            }

            val normalizedKey = trimmed.uppercase(Locale.ROOT).replace(' ', '_').replace('-', '_')
            LEGACY_LANGUAGE_MAP[normalizedKey]?.let { return it }

            val parts = trimmed.replace('_', '-').split('-').filter { it.isNotBlank() }
            if (parts.isEmpty() || parts.size > 2) {
                throw IllegalArgumentException("Unsupported language code: $targetLanguage")
            }

            val lang = parts[0].lowercase(Locale.ROOT)
            if (!lang.all { it in 'a'..'z' } || lang.length !in 2..3) {
                throw IllegalArgumentException("Unsupported language code: $targetLanguage")
            }

            return if (parts.size == 2) {
                val region = parts[1].uppercase(Locale.ROOT)
                "$lang-$region"
            } else {
                lang
            }
        }
    }
}

/** Windows' language as a translator code. */
fun systemLanguageCode(locale: Locale = AppLanguages.system): String =
    when (locale.language) {
        "" -> "en"
        "zh" -> if (locale.country in setOf("TW", "HK", "MO") || locale.script == "Hant") "zh-TW" else "zh-CN"
        // Java's older spellings.
        "in" -> "id"
        "iw" -> "he"
        "ji" -> "yi"
        else -> locale.language
    }

/** The languages that can be chosen, as saved value and English name: upstream's own list. */
fun translatorLanguages(): List<Pair<String, String>> {
    val text =
        LyricsTranslator::class.java
            .getResourceAsStream("/lyrics/translator_languages.json")
            ?.use { it.readBytes().decodeToString() }
            ?: return emptyList()
    return (Json.parseToJsonElement(text) as JsonArray).map { item ->
        val fields = item as JsonObject
        (fields.getValue("code") as JsonPrimitive).content to (fields.getValue("name") as JsonPrimitive).content
    }
}

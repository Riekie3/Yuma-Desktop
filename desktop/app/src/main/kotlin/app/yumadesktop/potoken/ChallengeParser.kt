/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/utils/potoken/ChallengeParser.kt,
 * PoTokenException.kt and PoTokenResult.kt @ 525b6cf. Desktop change: java.util.Base64
 * instead of okio.
 */
package app.yumadesktop.potoken

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.util.Base64

/** A minted pair: [playerToken] goes with one song's player request, [sessionToken] on stream addresses. */
data class PoTokenResult(
    val playerToken: String,
    val sessionToken: String,
) {
    override fun toString() = "PoTokenResult(<hidden>)"
}

class PoTokenException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** The browser page itself can't run BotGuard (a script syntax error): don't try again this run. */
class BrokenBrowserException(
    message: String,
) : Exception(message)

fun classifyJsError(error: String): Exception =
    if (error.contains("SyntaxError")) {
        BrokenBrowserException(error)
    } else {
        PoTokenException(error)
    }

private val json = Json { ignoreUnknownKeys = true }

/**
 * Parses the raw response from YouTube's `api/jnn/v1/Create` endpoint into a JSON object
 * that can be embedded directly into a JavaScript snippet for `runBotGuard()`.
 *
 * The response is a JSON array. The first element may be a nested JSON array (unscrambled
 * challenge); or the second a base64 string (scrambled challenge) that must be descrambled.
 *
 * The resulting challenge array contains (by index): [0] messageId, [1] interpreterJavascript
 * array (or null), [2] interpreterTrustedResourceUrl array (or null), [3] interpreterHash,
 * [4] program (base64), [5] globalName, [6] (unknown), [7] clientExperimentsStateBlob.
 */
fun parseCreateChallenge(rawResponse: String): String {
    val outer = json.parseToJsonElement(rawResponse).jsonArray

    val challenge =
        if (outer.size > 1 && (outer[1] as? JsonPrimitive)?.isString == true) {
            // Scrambled: base64-decode then add 97 to each byte
            val decoded = descramble(outer[1].jsonPrimitive.content)
            json.parseToJsonElement(decoded).jsonArray
        } else {
            outer[0].jsonArray
        }

    val program = challenge[4].jsonPrimitive.content
    val globalName = challenge[5].jsonPrimitive.content

    val interpreterJs =
        challenge[1]
            .takeIf { it !is JsonNull }
            ?.jsonArray
            ?.firstOrNull { (it as? JsonPrimitive)?.isString == true }

    val interpreterUrl =
        challenge[2]
            .takeIf { it !is JsonNull }
            ?.jsonArray
            ?.firstOrNull { (it as? JsonPrimitive)?.isString == true }

    return json.encodeToString(
        JsonObject.serializer(),
        JsonObject(
            mapOf(
                "program" to JsonPrimitive(program),
                "globalName" to JsonPrimitive(globalName),
                "interpreterJavascript" to
                    JsonObject(
                        mapOf(
                            "privateDoNotAccessOrElseSafeScriptWrappedValue" to (interpreterJs ?: JsonNull),
                            "privateDoNotAccessOrElseTrustedResourceUrlWrappedValue" to (interpreterUrl ?: JsonNull),
                        ),
                    ),
            ),
        ),
    )
}

/**
 * Parses the raw response from YouTube's `api/jnn/v1/GenerateIT` endpoint: a JavaScript
 * `Uint8Array(...)` of the integrity token, and its lifetime in seconds.
 */
fun parseIntegrityToken(rawResponse: String): Pair<String, Long> {
    val arr = json.parseToJsonElement(rawResponse).jsonArray
    val tokenU8 = base64ToJsUint8Array(arr[0].jsonPrimitive.content)
    val lifetimeSeconds = arr[1].jsonPrimitive.long
    return tokenU8 to lifetimeSeconds
}

/** Converts a plain-string identifier to a JavaScript `Uint8Array(...)` literal. */
fun stringToJsUint8Array(identifier: String): String {
    val bytes = identifier.toByteArray(Charsets.UTF_8)
    return "new Uint8Array([${bytes.joinToString(",") { (it.toInt() and 0xFF).toString() }}])"
}

/**
 * Converts a comma-separated byte list (output of `Uint8Array.toString()` in JS) to the
 * YouTube-specific base64 encoding used for PoTokens.
 */
fun commaSeparatedBytesToBase64(commaBytes: String): String =
    Base64
        .getEncoder()
        .encodeToString(
            commaBytes
                .split(",")
                .map { it.trim().toInt().toByte() }
                .toByteArray(),
        ).replace('+', '-')
        .replace('/', '_')

private fun descramble(base64Payload: String): String =
    base64ToByteArray(base64Payload)
        .map { (it + 97).toByte() }
        .toByteArray()
        .decodeToString()

private fun base64ToJsUint8Array(base64: String): String {
    val bytes = base64ToByteArray(base64)
    return "new Uint8Array([${bytes.joinToString(",") { (it.toInt() and 0xFF).toString() }}])"
}

private fun base64ToByteArray(base64: String): ByteArray {
    val normalised =
        base64
            .replace('-', '+')
            .replace('_', '/')
            .replace('.', '=')
    return try {
        Base64.getMimeDecoder().decode(normalised)
    } catch (error: IllegalArgumentException) {
        throw PoTokenException("Cannot decode base64: ${base64.take(40)}…", error)
    }
}

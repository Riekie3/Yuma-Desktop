/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/settings/integrations/
 * ListenBrainzManager.kt @ 525b6cf (the `playing_now` and `single` submissions). Changed for the
 * desktop: the app's own connection (proxy and DNS settings apply), the body made with
 * kotlinx.serialization instead of text, and a token check (`validate-token`).
 */
package app.yumadesktop.scrobble

import app.yumadesktop.potoken.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** ListenBrainz did not take the request. [status] is its HTTP status. */
class ListenBrainzException(
    val status: Int,
    message: String,
) : IOException(message)

/**
 * Talks to ListenBrainz (task 7.2). The user's token goes in the `Authorization` header and
 * nowhere else; it is never put in the address or in a log line.
 */
class ListenBrainzClient(
    private val calls: Call.Factory,
    private val baseUrl: String = DEFAULT_URL,
) {
    /** Asks ListenBrainz whose token this is. Returns the user name, or throws when it is not valid. */
    suspend fun validate(token: String): String =
        withContext(Dispatchers.IO) {
            val request =
                Request
                    .Builder()
                    .url("${baseUrl}1/validate-token")
                    .get()
                    .header("Authorization", "Token ${token.trim()}")
                    .header("User-Agent", USER_AGENT)
                    .build()
            calls.newCall(request).await().use { response ->
                val body = response.body.string()
                if (!response.isSuccessful) throw ListenBrainzException(response.code, "ListenBrainz said ${response.code}")
                val answer = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
                if (answer?.get("valid")?.jsonPrimitive?.booleanOrNull != true) throw ListenBrainzException(401, "The token is not valid")
                answer["user_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            }
        }

    /** Tells ListenBrainz what is playing now. */
    suspend fun playingNow(
        token: String,
        play: ScrobblePlay,
    ) = submit(token, "playing_now", play, withListenedAt = false)

    /** Saves a finished listen, dated when the song started. */
    suspend fun listen(
        token: String,
        play: ScrobblePlay,
    ) = submit(token, "single", play, withListenedAt = true)

    private suspend fun submit(
        token: String,
        type: String,
        play: ScrobblePlay,
        withListenedAt: Boolean,
    ) = withContext(Dispatchers.IO) {
        val body = submission(type, play, withListenedAt).toString().toRequestBody(JSON)
        val request =
            Request
                .Builder()
                .url("${baseUrl}1/submit-listens")
                .post(body)
                .header("Authorization", "Token ${token.trim()}")
                .header("User-Agent", USER_AGENT)
                .build()
        calls.newCall(request).await().use { response ->
            if (!response.isSuccessful) throw ListenBrainzException(response.code, "ListenBrainz said ${response.code}")
        }
    }

    companion object {
        const val DEFAULT_URL = "https://api.listenbrainz.org/"
        private const val USER_AGENT = "YumaDesktop (https://github.com/Riekie3/Yuma-Desktop)"
        private val JSON = "application/json".toMediaType()

        /** The body of a submission, as ListenBrainz's API describes it. */
        internal fun submission(
            type: String,
            play: ScrobblePlay,
            withListenedAt: Boolean,
        ): JsonObject =
            buildJsonObject {
                put("listen_type", type)
                put(
                    "payload",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                if (withListenedAt) put("listened_at", play.startedAtSeconds)
                                put(
                                    "track_metadata",
                                    buildJsonObject {
                                        put("artist_name", play.artist)
                                        put("track_name", play.title)
                                        play.album?.takeIf { it.isNotBlank() }?.let { put("release_name", it) }
                                        put(
                                            "additional_info",
                                            buildJsonObject {
                                                put("submission_client", "Yuma Desktop")
                                                play.durationSeconds?.let { put("duration_ms", it * 1000L) }
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    },
                )
            }
    }
}

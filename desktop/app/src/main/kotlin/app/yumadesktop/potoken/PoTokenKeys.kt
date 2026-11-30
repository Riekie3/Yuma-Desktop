/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.potoken

import app.yumadesktop.platform.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * The two values YouTube's own web player sends with its BotGuard requests: the "web PO request
 * key" and the API key. Upstream has them written into its code; the desktop reads them from
 * YouTube's player script instead (hard rule 2: no keys in our code). Not secrets: every
 * browser that opens youtube.com gets them.
 */
@Serializable
data class BotGuardKeys(
    val requestKey: String,
    val apiKey: String,
)

/** Finds [BotGuardKeys] in the text of YouTube's player script (`base.js`), or null. */
fun findBotGuardKeys(playerScript: String): BotGuardKeys? {
    val requestKey =
        REQUEST_KEY_PATTERN.find(playerScript)?.let { match ->
            // `return b ? b : <condition> ? "other key" : "web key"`: the last one is the plain web player's.
            match.groupValues[2].ifEmpty { match.groupValues[1] }
        }
    val apiKey = API_KEY_PATTERN.find(playerScript)?.groupValues?.get(1)
    if (requestKey.isNullOrEmpty() || apiKey.isNullOrEmpty()) return null
    return BotGuardKeys(requestKey, apiKey)
}

private val REQUEST_KEY_PATTERN =
    Regex(""""html5_web_po_request_key"\);return\s*\w+\?\w+:(?:[^"?;]{1,80}\?"([\w-]{10,64})":)?"([\w-]{10,64})"""")
private val API_KEY_PATTERN = Regex(""""X-Goog-Api-Key"]\s*=\s*"(AIza[\w-]{35})"""")

/**
 * Gets [BotGuardKeys] for the current YouTube player: the player's id comes from the small
 * `iframe_api` script; the 3 MB player script is only downloaded when that id is new. The
 * result is kept in `cache/potoken-keys.json` (public values, see [BotGuardKeys]).
 */
class PoTokenKeys(
    private val cacheFile: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val http: () -> OkHttpClient,
) {
    @Serializable
    private data class Saved(
        val playerId: String,
        val keys: BotGuardKeys,
        val checkedAtMs: Long,
    )

    private val mutex = Mutex()
    private var known: Saved? = null

    suspend fun get(): BotGuardKeys =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                val saved = known ?: readSaved()
                if (saved != null && clock() - saved.checkedAtMs < RECHECK_MS) {
                    known = saved
                    return@withContext saved.keys
                }
                val playerId = currentPlayerId()
                val keys =
                    if (saved != null && saved.playerId == playerId) {
                        saved.keys
                    } else {
                        val script = fetch("https://www.youtube.com/s/player/$playerId/player_ias.vflset/en_US/base.js")
                        findBotGuardKeys(script)
                            ?: throw PoTokenException("BotGuard keys not found in YouTube player $playerId")
                    }
                val fresh = Saved(playerId, keys, clock())
                known = fresh
                runCatching {
                    cacheFile.parentFile?.mkdirs()
                    cacheFile.writeText(json.encodeToString(Saved.serializer(), fresh))
                }
                Log.i(TAG, "BotGuard keys read from YouTube player $playerId")
                keys
            }
        }

    private fun readSaved(): Saved? =
        runCatching { json.decodeFromString(Saved.serializer(), cacheFile.readText()) }.getOrNull()

    private fun currentPlayerId(): String {
        val api = fetch("https://www.youtube.com/iframe_api")
        return PLAYER_ID_PATTERN.find(api)?.groupValues?.get(1)
            ?: throw PoTokenException("YouTube player id not found")
    }

    private fun fetch(url: String): String {
        val request = Request.Builder().url(url).header("User-Agent", BROWSER_USER_AGENT).build()
        http().newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("YouTube answered ${response.code}")
            return response.body?.string() ?: throw IOException("Empty answer")
        }
    }

    private companion object {
        const val TAG = "potoken"
        const val RECHECK_MS = 6 * 60 * 60 * 1000L
        // In iframe_api the address is written with escaped slashes: \/s\/player\/<id>\/
        val PLAYER_ID_PATTERN = Regex("""/s\\?/player\\?/([0-9a-zA-Z_-]{6,16})\\?/""")
        val json = Json { ignoreUnknownKeys = true }
    }
}

/** What upstream's BotGuard page sends as its browser (a desktop Chrome). */
const val BROWSER_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.3"

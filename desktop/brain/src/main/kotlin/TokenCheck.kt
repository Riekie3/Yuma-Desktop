/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// Rebuilt from SmokePoToken.kt, for one song and one try (step R7.2).
package app.yumadesktop.brain

import app.yumadesktop.platform.Log
import app.yumadesktop.player.MpvPlayerEngine
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.potoken.GeneratorPoTokenSource
import app.yumadesktop.potoken.PoTokenGenerator
import app.yumadesktop.potoken.PoTokenSettings
import app.yumadesktop.stream.OkHttpStreamProbe
import app.yumadesktop.stream.StreamResolveException
import app.yumadesktop.stream.StreamResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import re.muwmix.yuma.innertube.SearchFilter
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.innertube.models.SongItem

private const val TAG = "tokencheck"
private const val PLAY_MS = 8_000L
private const val SONG_TIMEOUT_MS = 40_000L

/** How long the token page stays open after the song, so that its memory can be measured. */
private const val HOLD_MS = 8_000L

private const val NO_SONG = "xxxxxxxxxxx"
private const val NO_VISITOR = "made-up-visitor"

/**
 * For checks only ("test_po_token", development builds): finds one song, makes its tokens, asks
 * YouTube Music's web client for it once, and plays it for some seconds with no sound at all (the
 * player's "null" output). Nothing is tried a second time. Token values and stream addresses are
 * never logged.
 */
internal suspend fun checkPoToken(
    app: App,
    query: String,
) {
    try {
        oneSong(app, query)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        Log.w(TAG, "Failed: ${error.javaClass.simpleName}")
    } finally {
        app.koin.get<PoTokenGenerator>().release()
        Log.i(TAG, "Done; token page open: ${app.koin.get<PoTokenGenerator>().isRunning}")
    }
}

private suspend fun oneSong(
    app: App,
    query: String,
) {
    val session = app.koin.get<app.yumadesktop.youtube.YouTubeSession>()
    val song =
        withContext(Dispatchers.IO) {
            session.prepare()
            YouTube
                .search(query, SearchFilter.FILTER_SONG)
                .onFailure { Log.w(TAG, "Search failed: ${it.javaClass.simpleName}") }
                .getOrNull()
                ?.items
                ?.filterIsInstance<SongItem>()
                ?.firstOrNull()
        }
    val visitorData = YouTube.currentPlaybackAuthState().visitorData
    val generator = app.koin.get<PoTokenGenerator>()
    if (!generator.isAvailable) return Log.w(TAG, "No browser for tokens")

    // Without YouTube Music a token can still be made: it is bound to whatever text it is given,
    // and BotGuard runs on www.youtube.com. Only the song cannot be tried then.
    val real = song != null && visitorData != null
    val videoId = song?.id ?: NO_SONG
    val tokens = withContext(Dispatchers.IO) { generator.mintToken(videoId, visitorData ?: NO_VISITOR) }
    if (tokens == null) return Log.w(TAG, "Tokens: NOT made")
    val bound = if (real) "for the song" else "bound to made-up text"
    Log.i(TAG, "Tokens: made $bound (player ${tokens.playerToken.length} chars, session ${tokens.sessionToken.length} chars)")
    if (!real) {
        delay(HOLD_MS)
        return Log.w(TAG, "Song NOT tried: YouTube Music did not answer")
    }

    val network = app.koin.get<app.yumadesktop.network.AppNetwork>()
    val webOnly =
        StreamResolver(
            session,
            app.paths.cache,
            probe = OkHttpStreamProbe { network.client },
            poTokens = GeneratorPoTokenSource(generator) { PoTokenSettings(webClientPoTokenEnabled = true) },
            clientFilter = { it.clientName == "WEB_REMIX" },
        )
    val stream =
        try {
            webOnly.resolve(videoId)
        } catch (error: StreamResolveException) {
            return Log.w(TAG, "Web client: ${error.reason}")
        }
    Log.i(TAG, "Web client: stream ${stream.itag} works")

    MpvPlayerEngine.create("null").use { engine ->
        engine.setVolume(0f)
        engine.load(stream.url, stream.headers, startPositionMs = 0, playWhenReady = true)
        withTimeoutOrNull(SONG_TIMEOUT_MS) {
            while (engine.status.value != PlaybackStatus.PLAYING || engine.positionMs.value < PLAY_MS) delay(250)
        }
        Log.i(TAG, "Song: ${engine.status.value} at ${engine.positionMs.value / 1000} s")
        delay(HOLD_MS)
    }
}

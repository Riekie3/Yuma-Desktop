/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop

import app.yumadesktop.platform.AppPaths
import app.yumadesktop.platform.Log
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.toTrack
import app.yumadesktop.potoken.GeneratorPoTokenSource
import app.yumadesktop.potoken.PoTokenGenerator
import app.yumadesktop.potoken.PoTokenSettings
import app.yumadesktop.stream.OkHttpStreamProbe
import app.yumadesktop.stream.StreamResolveException
import app.yumadesktop.stream.StreamResolver
import app.yumadesktop.network.AppNetwork
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.innertube.SearchFilter
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import org.koin.core.Koin

/**
 * Check run for task 4.2 (`-Dyuma.smokePoToken=<search>`), with the volume at 0:
 * 1. makes tokens for the first 5 songs found (the first one starts the hidden BotGuard page);
 * 2. asks YouTube Music's web client for each song with its tokens (the only client that uses
 *    them when signed in), so the log shows whether YouTube accepts them;
 * 3. plays the 5 songs one after another through the normal player, 8 s each.
 * Token values are never logged, only whether one was made and how long it is.
 */
internal suspend fun smokePoToken(
    query: String,
    koin: Koin,
    player: PlayerController,
) {
    val tag = "smoke"
    val session = koin.get<YouTubeSession>()
    val songs =
        withContext(Dispatchers.IO) {
            session.prepare()
            YouTube.search(query, SearchFilter.FILTER_SONG).getOrNull()?.items?.filterIsInstance<SongItem>()?.take(SONGS)
        }
    if (songs.isNullOrEmpty()) return Log.w(tag, "Smoke PoToken: nothing found for '$query'")
    val auth = YouTube.currentPlaybackAuthState()
    Log.i(tag, "Smoke PoToken: ${songs.size} songs, signed in: ${auth.hasPlaybackLoginContext}")

    val generator = koin.get<PoTokenGenerator>()
    val visitorData = auth.visitorData
    if (visitorData == null || !generator.isAvailable) {
        Log.w(tag, "Smoke PoToken: no visitor data or no browser (available: ${generator.isAvailable})")
    } else {
        for (song in songs) {
            val tokens = withContext(Dispatchers.IO) { generator.mintToken(song.id, visitorData) }
            Log.i(
                tag,
                "Smoke PoToken: ${song.id} tokens " +
                    (tokens?.let { "made (player ${it.playerToken.length} chars, session ${it.sessionToken.length} chars)" } ?: "NOT made"),
            )
        }
    }

    // YouTube Music's web client only, with tokens: its answer shows whether YouTube takes them.
    val network = koin.get<AppNetwork>()
    val webOnly =
        StreamResolver(
            session,
            koin.get<AppPaths>().cache,
            probe = OkHttpStreamProbe { network.client },
            poTokens = GeneratorPoTokenSource(generator) { PoTokenSettings() },
            clientFilter = { it.clientName == "WEB_REMIX" },
        )
    for (song in songs) {
        val outcome =
            runCatching { webOnly.resolve(song.id) }
                .fold({ "stream ${it.itag} works" }, { (it as? StreamResolveException)?.reason?.name ?: it.javaClass.simpleName })
        Log.i(tag, "Smoke PoToken: web client for ${song.id}: $outcome")
    }

    // The five songs one after another through the normal player (each started on its own,
    // so a song that fails can't move the others along).
    player.setVolume(0f)
    var played = 0
    for ((index, song) in songs.withIndex()) {
        player.play(listOf(song.toTrack()))
        withTimeoutOrNull(SONG_TIMEOUT_MS) {
            while (true) {
                val now = player.state.value
                if (now.status == PlaybackStatus.PLAYING && player.positionMs.value >= PLAY_MS) break
                if (now.problem != null) break
                delay(250)
            }
        }
        val now = player.state.value
        val playing = now.track?.id == song.id && now.status == PlaybackStatus.PLAYING && player.positionMs.value >= PLAY_MS
        if (playing) played++
        Log.i(
            tag,
            "Smoke PoToken: song ${index + 1}/${songs.size} ${song.id}: " +
                "${now.status} at ${player.positionMs.value / 1000} s, problem ${now.problem ?: "none"}",
        )
    }
    player.pause()
    Log.i(tag, "Smoke PoToken: $played of ${songs.size} songs played in a row; BotGuard page open: ${generator.isRunning}")
}

private const val SONGS = 5
private const val SONG_TIMEOUT_MS = 40_000L
private const val PLAY_MS = 8_000L

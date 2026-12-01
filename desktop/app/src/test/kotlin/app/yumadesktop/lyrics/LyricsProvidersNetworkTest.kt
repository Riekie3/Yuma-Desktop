/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.lyrics

import app.yumadesktop.network.AppNetwork
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The real lyrics providers (task 6.1). YouTube's two are left out: they ask YouTube, which the
 * tests should do as little as possible.
 */
class LyricsProvidersNetworkTest {
    @get:Rule
    val folder = TemporaryFolder()

    // Adele, "Hello": the video id is only used by the providers that look songs up by it.
    private val song = LyricsSong("YQHsXMglC9A", "Hello", "Adele", "25", 295)

    @Test
    fun aWellKnownSongHasSyncedLyricsFromAtLeastTwoProviders() =
        runBlocking {
            LyricsHttp(AppNetwork()).use { http ->
                http.prepare()
                val asked = AllLyricsProviders - setOf(YouTubeLyricsProvider, YouTubeSubtitleLyricsProvider)
                val kinds =
                    asked
                        .map { provider ->
                            async {
                                val answer =
                                    withTimeoutOrNull(30_000) {
                                        runCatching {
                                            provider.getLyrics(song.id, song.title, song.artists, song.album, song.duration).getOrNull()
                                        }.getOrNull()
                                    }
                                val kind = LyricsCandidatesManager.syncKindOf(answer?.let(LrcParser::lyricsOrNotFound))
                                println("${provider.name}: $kind")
                                provider.name to kind
                            }
                        }.awaitAll()
                val synced = kinds.filter { it.second == LyricsSyncKind.LINE || it.second == LyricsSyncKind.WORD }
                assertTrue("Synced lyrics from: $synced", synced.size >= 2)

                // And the helper as the app uses it, with those providers.
                val settings = SettingsStore(File(folder.root, "settings.preferences_pb"))
                val best = LyricsHelper(settings, asked, beforeAsking = http::prepare).getLyrics(song)
                val bestKind = LyricsCandidatesManager.syncKindOf(best)
                println("Best: $bestKind")
                assertTrue("Best: $bestKind", bestKind == LyricsSyncKind.LINE || bestKind == LyricsSyncKind.WORD)
            }
        }
}

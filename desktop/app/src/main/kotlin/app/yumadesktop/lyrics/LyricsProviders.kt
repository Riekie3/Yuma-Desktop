/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/lyrics/LyricsProvider.kt and
 * lyrics/providers/ (all nine providers) @ 525b6cf
 */
package app.yumadesktop.lyrics

import androidx.datastore.preferences.core.Preferences
import app.yumadesktop.platform.Log
import app.yumadesktop.settings.EnableBetterLyricsKey
import app.yumadesktop.settings.EnableKugouKey
import app.yumadesktop.settings.EnableLrcLibKey
import app.yumadesktop.settings.EnablePortatoLyricsKey
import app.yumadesktop.settings.EnableSimpMusicLyricsKey
import app.yumadesktop.settings.EnableUnisonLyricsKey
import app.yumadesktop.settings.EnableYouLyPlusLyricsKey
import moe.rukamori.archivetune.betterlyrics.BetterLyrics
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.kugou.KuGou
import moe.rukamori.archivetune.lrclib.LrcLib
import moe.rukamori.archivetune.simpmusic.SimpMusicLyrics
import moe.rukamori.archivetune.unison.Unison
import moe.rukamori.archivetune.youlyplus.YouLyPlus

/** A place lyrics can be asked from. */
interface LyricsProvider {
    val name: String

    /** The setting that switches it off; null for the ones that are always asked. */
    val enabledKey: Preferences.Key<Boolean>? get() = null

    suspend fun getLyrics(
        id: String,
        title: String,
        artist: String,
        album: String?,
        duration: Int,
    ): Result<String>

    suspend fun getAllLyrics(
        id: String,
        title: String,
        artist: String,
        album: String?,
        duration: Int,
        callback: (String) -> Unit,
    ) {
        getLyrics(id, title, artist, album, duration).onSuccess(callback)
    }
}

private const val TAG = "lyrics"

object BetterLyricsProvider : LyricsProvider {
    init {
        BetterLyrics.logger = { Log.i(TAG, "BetterLyrics: $it") }
    }

    override val name = "BetterLyrics"
    override val enabledKey = EnableBetterLyricsKey

    override suspend fun getLyrics(id: String, title: String, artist: String, album: String?, duration: Int): Result<String> =
        BetterLyrics.getLyrics(title = title, artist = artist, album = album, durationSeconds = duration)

    override suspend fun getAllLyrics(
        id: String,
        title: String,
        artist: String,
        album: String?,
        duration: Int,
        callback: (String) -> Unit,
    ) {
        BetterLyrics.getAllLyrics(title = title, artist = artist, album = album, durationSeconds = duration, callback = callback)
    }
}

object PortatoLyricsProvider : LyricsProvider {
    override val name = "Better Lyrics Portato"
    override val enabledKey = EnablePortatoLyricsKey

    override suspend fun getLyrics(id: String, title: String, artist: String, album: String?, duration: Int): Result<String> =
        BetterLyrics.getPortatoLyrics(title = title, artist = artist, album = album, durationSeconds = duration)

    override suspend fun getAllLyrics(
        id: String,
        title: String,
        artist: String,
        album: String?,
        duration: Int,
        callback: (String) -> Unit,
    ) {
        BetterLyrics.getAllPortatoLyrics(title = title, artist = artist, album = album, durationSeconds = duration, callback = callback)
    }
}

object YouLyPlusLyricsProvider : LyricsProvider {
    init {
        YouLyPlus.logger = { Log.i(TAG, "YouLyPlus: $it") }
    }

    override val name = "YouLyPlus"
    override val enabledKey = EnableYouLyPlusLyricsKey

    override suspend fun getLyrics(id: String, title: String, artist: String, album: String?, duration: Int): Result<String> =
        YouLyPlus.getLyrics(title = title, artist = artist, album = album, durationSeconds = duration)

    override suspend fun getAllLyrics(
        id: String,
        title: String,
        artist: String,
        album: String?,
        duration: Int,
        callback: (String) -> Unit,
    ) {
        YouLyPlus.getAllLyrics(title = title, artist = artist, album = album, durationSeconds = duration, callback = callback)
    }
}

object LrcLibLyricsProvider : LyricsProvider {
    override val name = "LrcLib"
    override val enabledKey = EnableLrcLibKey

    override suspend fun getLyrics(id: String, title: String, artist: String, album: String?, duration: Int): Result<String> =
        LrcLib.getLyrics(title, artist, duration)

    override suspend fun getAllLyrics(
        id: String,
        title: String,
        artist: String,
        album: String?,
        duration: Int,
        callback: (String) -> Unit,
    ) {
        LrcLib.getAllLyrics(title, artist, duration, null, callback)
    }
}

object KuGouLyricsProvider : LyricsProvider {
    override val name = "Kugou"
    override val enabledKey = EnableKugouKey

    override suspend fun getLyrics(id: String, title: String, artist: String, album: String?, duration: Int): Result<String> =
        KuGou.getLyrics(title, artist, duration)

    override suspend fun getAllLyrics(
        id: String,
        title: String,
        artist: String,
        album: String?,
        duration: Int,
        callback: (String) -> Unit,
    ) {
        KuGou.getAllPossibleLyricsOptions(title, artist, duration, callback)
    }
}

object SimpMusicLyricsProvider : LyricsProvider {
    override val name = "SimpMusic"
    override val enabledKey = EnableSimpMusicLyricsKey

    override suspend fun getLyrics(id: String, title: String, artist: String, album: String?, duration: Int): Result<String> =
        SimpMusicLyrics.getLyrics(videoId = id, duration = duration)

    override suspend fun getAllLyrics(
        id: String,
        title: String,
        artist: String,
        album: String?,
        duration: Int,
        callback: (String) -> Unit,
    ) {
        SimpMusicLyrics.getAllLyrics(videoId = id, duration = duration, callback = callback)
    }
}

object UnisonLyricsProvider : LyricsProvider {
    init {
        Unison.logger = { Log.i(TAG, "Unison: $it") }
    }

    override val name = "Unison"
    override val enabledKey = EnableUnisonLyricsKey

    override suspend fun getLyrics(id: String, title: String, artist: String, album: String?, duration: Int): Result<String> =
        Unison.getLyrics(videoId = id, title = title, artist = artist, album = album, durationSeconds = duration)

    override suspend fun getAllLyrics(
        id: String,
        title: String,
        artist: String,
        album: String?,
        duration: Int,
        callback: (String) -> Unit,
    ) {
        Unison.getAllLyrics(
            videoId = id,
            title = title,
            artist = artist,
            album = album,
            durationSeconds = duration,
            callback = callback,
        )
    }
}

object YouTubeLyricsProvider : LyricsProvider {
    override val name = "YouTube Music"

    override suspend fun getLyrics(id: String, title: String, artist: String, album: String?, duration: Int): Result<String> =
        runCatching {
            val nextResult = YouTube.next(WatchEndpoint(videoId = id)).getOrThrow()
            YouTube
                .lyrics(
                    endpoint =
                        nextResult.lyricsEndpoint
                            ?: throw IllegalStateException("Lyrics endpoint not found"),
                ).getOrThrow() ?: throw IllegalStateException("Lyrics unavailable")
        }
}

object YouTubeSubtitleLyricsProvider : LyricsProvider {
    override val name = "YouTube Subtitle"

    override suspend fun getLyrics(id: String, title: String, artist: String, album: String?, duration: Int): Result<String> =
        YouTube.transcript(id)
}

/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/lyrics/LyricsCandidatesManager.kt
 * @ 525b6cf
 */
package app.yumadesktop.lyrics

import androidx.collection.LruCache
import app.yumadesktop.data.db.entities.LyricsEntity
import app.yumadesktop.settings.PreferredLyricsProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

enum class LyricsSyncKind {
    NONE,
    PLAIN,
    LINE,
    WORD,
}

data class CandidateState(
    val isChecking: Boolean = true,
    val lyrics: String? = null,
    val syncKind: LyricsSyncKind = LyricsSyncKind.NONE,
)

/** What each provider has for a song, for choosing a provider by hand. */
object LyricsCandidatesManager {
    private val cache = LruCache<String, Map<PreferredLyricsProvider, CandidateState>>(20)

    fun getCached(songId: String): Map<PreferredLyricsProvider, CandidateState>? = cache[songId]

    fun updateCache(
        songId: String,
        provider: PreferredLyricsProvider,
        state: CandidateState,
    ) {
        synchronized(cache) {
            val current = cache[songId]?.toMutableMap() ?: mutableMapOf()
            current[provider] = state
            cache.put(songId, current)
        }
    }

    suspend fun checkCandidate(
        provider: PreferredLyricsProvider,
        song: LyricsSong,
        impl: LyricsProvider = provider.provider(),
    ): CandidateState {
        val result =
            try {
                withTimeoutOrNull(CHECK_TIMEOUT_MS) {
                    impl.getLyrics(song.id, song.title, song.artists, song.album, song.duration).getOrNull()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }

        val validLyrics = result?.takeIf { it.isNotBlank() && it != LyricsEntity.LYRICS_NOT_FOUND }
        val syncKind = syncKindOf(validLyrics)

        return CandidateState(
            isChecking = false,
            lyrics = if (syncKind == LyricsSyncKind.NONE) null else validLyrics,
            syncKind = syncKind,
        )
    }

    fun syncKindOf(lyrics: String?): LyricsSyncKind {
        fun hasText(entries: List<LyricsEntry>) = entries.any { !it.isInstrumental && it.text.isNotBlank() }
        return when {
            lyrics == null -> LyricsSyncKind.NONE
            LrcParser.isTtml(lyrics) -> {
                val parsed = runCatching { LrcParser.parseTtml(lyrics) }.getOrNull().orEmpty()
                when {
                    !hasText(parsed) -> LyricsSyncKind.NONE
                    parsed.any { !it.words.isNullOrEmpty() } -> LyricsSyncKind.WORD
                    else -> LyricsSyncKind.LINE
                }
            }
            LrcParser.hasWordSyncedLyrics(lyrics) -> {
                val parsed = runCatching { LrcParser.parseLyrics(lyrics) }.getOrNull().orEmpty()
                if (hasText(parsed)) LyricsSyncKind.WORD else LyricsSyncKind.NONE
            }
            LrcParser.isLineSyncedLrc(lyrics) -> {
                val parsed = runCatching { LrcParser.parseLyrics(lyrics) }.getOrNull().orEmpty()
                if (hasText(parsed)) LyricsSyncKind.LINE else LyricsSyncKind.NONE
            }
            LrcParser.hasMeaningfulLyricsContent(lyrics) -> LyricsSyncKind.PLAIN
            else -> LyricsSyncKind.NONE
        }
    }

    private const val CHECK_TIMEOUT_MS = 7_000L
}

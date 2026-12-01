/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.lyrics

import androidx.compose.runtime.staticCompositionLocalOf
import app.yumadesktop.data.db.LyricsDao
import app.yumadesktop.data.db.entities.LyricsEntity
import app.yumadesktop.data.db.entities.LyricsEntity.Companion.LYRICS_NOT_FOUND
import app.yumadesktop.lyrics.language.romanizationPreferences
import app.yumadesktop.lyrics.language.romanizeLines
import app.yumadesktop.platform.Log
import app.yumadesktop.player.Track
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val TAG = "lyrics"

/** What the lyrics screen knows about one song. */
sealed interface SongLyrics {
    data object Loading : SongLyrics

    data object NotFound : SongLyrics

    /** [synced]: the lines carry times, so they light up in turn and can be clicked. */
    data class Found(
        val lines: List<LyricsEntry>,
        val synced: Boolean,
    ) : SongLyrics
}

/**
 * The lyrics of songs, ready to show. Lyrics come from the database, or from the providers and are
 * then saved. The last [kept] songs stay in memory, so going back to one (or on to a preloaded
 * one, task 6.3) shows it at once.
 *
 * "Nothing found" is remembered only while the app runs: a provider that was down, or a computer
 * that was offline, must not leave a song without lyrics for good.
 */
class LyricsController(
    private val dao: LyricsDao,
    private val fetch: suspend (LyricsSong, forceRefresh: Boolean) -> String,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val kept: Int = 30,
    /** Needed for what the settings switch on: Latin letters (6.4) and translations (6.5). */
    private val settings: SettingsStore? = null,
) : AutoCloseable {
    constructor(
        dao: LyricsDao,
        helper: LyricsHelper,
        settings: SettingsStore,
    ) : this(dao, { song, forceRefresh -> helper.getLyrics(song, forceRefresh = forceRefresh) }, settings = settings)

    /**
     * The lines of [lyrics] in Latin letters, by their place in the list, following the settings.
     * Empty where there is nothing to add.
     */
    fun romanizations(lyrics: SongLyrics.Found): Flow<Map<Int, String>> {
        val settings = settings ?: return flowOf(emptyMap())
        return settings.data
            .map { it.romanizationPreferences() }
            .distinctUntilChanged()
            .map { romanizeLines(lyrics.lines, it) }
            .flowOn(Dispatchers.Default)
    }

    /** In the order last used; also the lock for itself. */
    private val songs = LinkedHashMap<String, MutableStateFlow<SongLyrics>>(16, 0.75f, true)

    /** The lyrics of [track], loading them if that has not happened yet. Never blocks. */
    fun lyrics(track: Track): StateFlow<SongLyrics> =
        synchronized(songs) {
            songs[track.id]?.let { return it.asStateFlow() }
            val state = MutableStateFlow<SongLyrics>(SongLyrics.Loading)
            songs[track.id] = state
            val oldest = songs.keys.iterator()
            while (songs.size > kept && oldest.hasNext()) {
                oldest.next()
                oldest.remove()
            }
            load(track, state, askAgain = false)
            state.asStateFlow()
        }

    /**
     * Loads the lyrics of [track] ahead of time and returns when that is done. "Nothing found" is
     * forgotten again, so that the song is asked about once more when it plays.
     */
    suspend fun preload(track: Track) {
        val new = synchronized(songs) { track.id !in songs }
        val loaded = lyrics(track).first { it != SongLyrics.Loading }
        if (new && loaded == SongLyrics.NotFound) synchronized(songs) { songs.remove(track.id) }
    }

    /** Asks the providers again, also when lyrics are saved already. */
    fun searchAgain(track: Track) {
        synchronized(songs) {
            // Already searching: one search at a time is enough.
            if (track.id in loading) return
            val state = songs.getOrPut(track.id) { MutableStateFlow(SongLyrics.Loading) }
            val before = state.value
            state.value = SongLyrics.Loading
            load(track, state, askAgain = true, before = before)
        }
    }

    /** Songs being loaded right now; guarded by [songs]. */
    private val loading = mutableSetOf<String>()

    private fun load(
        track: Track,
        state: MutableStateFlow<SongLyrics>,
        askAgain: Boolean,
        before: SongLyrics? = null,
    ) {
        loading += track.id
        scope.launch {
            try {
                val saved = if (askAgain) null else dao.getLyricsById(track.id)?.lyrics?.takeIf { it != LYRICS_NOT_FOUND }
                val text = saved ?: fetch(track.lyricsSong(), askAgain)
                val parsed = parseSongLyrics(text, (track.durationSeconds ?: 0) * 1000L)
                if (saved == null && parsed is SongLyrics.Found) {
                    dao.replaceLyrics(track.id, text, LyricsEntity.Source.REMOTE.value)
                }
                // A new search that finds nothing keeps what was there.
                state.value = if (parsed == SongLyrics.NotFound && before is SongLyrics.Found) before else parsed
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The message can hold the song's name or an address: only the kind is logged.
                Log.w(TAG, "Lyrics could not be loaded (${e.javaClass.simpleName})")
                state.value = before as? SongLyrics.Found ?: SongLyrics.NotFound
            } finally {
                synchronized(songs) { loading -= track.id }
            }
        }
    }

    override fun close() {
        scope.cancel()
    }
}

/** The song as the providers are asked for it. */
fun Track.lyricsSong(): LyricsSong = LyricsSong(id, title, artists, albumName, durationSeconds ?: -1)

/** Turns a provider's answer (TTML, LRC or plain text) into lines. */
fun parseSongLyrics(
    lyrics: String,
    durationMs: Long = 0L,
): SongLyrics {
    val text = LrcParser.lyricsOrNotFound(lyrics)
    if (text == LYRICS_NOT_FOUND) return SongLyrics.NotFound
    val timed =
        when {
            LrcParser.isTtml(text) -> LrcParser.parseTtml(text)
            LrcParser.isLineSyncedLrc(text) -> LrcParser.parseLyrics(text)
            else -> emptyList()
        }
    if (timed.isNotEmpty()) {
        return SongLyrics.Found(LrcParser.insertInstrumentalBreaks(timed, durationMs), synced = true)
    }
    // Plain words, or timed ones that could not be read: show them without times.
    val plain = LrcParser.displayLyricsText(text).lines().map { LyricsEntry(time = -1L, text = it.trim()) }
    return if (plain.all { it.text.isEmpty() }) SongLyrics.NotFound else SongLyrics.Found(plain, synced = false)
}

val LocalLyrics = staticCompositionLocalOf<LyricsController?> { null }

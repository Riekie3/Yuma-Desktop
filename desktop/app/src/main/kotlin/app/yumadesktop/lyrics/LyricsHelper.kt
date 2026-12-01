/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/lyrics/LyricsHelper.kt @ 525b6cf
 * (its SharedLyricsEngine is LyricsHttp.kt here).
 */
package app.yumadesktop.lyrics

import androidx.collection.LruCache
import app.yumadesktop.data.db.entities.LyricsEntity.Companion.LYRICS_NOT_FOUND
import app.yumadesktop.platform.Log
import app.yumadesktop.settings.LyricsProviderOrderKey
import app.yumadesktop.settings.PreferredLyricsProvider
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.deserializeLyricsProviderOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the providers are asked with. [duration] is in seconds, -1 when unknown. */
data class LyricsSong(
    val id: String,
    val title: String,
    val artists: String,
    val album: String?,
    val duration: Int,
)

data class LyricsResult(
    val providerName: String,
    val lyrics: String,
)

/** Every provider, in the order used for the ones the user cannot put in order. */
val AllLyricsProviders: List<LyricsProvider> by lazy {
    listOf(
        BetterLyricsProvider,
        PortatoLyricsProvider,
        YouLyPlusLyricsProvider,
        LrcLibLyricsProvider,
        KuGouLyricsProvider,
        SimpMusicLyricsProvider,
        UnisonLyricsProvider,
        YouTubeSubtitleLyricsProvider,
        YouTubeLyricsProvider,
    )
}

/** The provider behind a name in the order settings. */
fun PreferredLyricsProvider.provider(): LyricsProvider =
    when (this) {
        PreferredLyricsProvider.BETTER_LYRICS -> BetterLyricsProvider
        PreferredLyricsProvider.PORTATO -> PortatoLyricsProvider
        PreferredLyricsProvider.YOULY_PLUS -> YouLyPlusLyricsProvider
        PreferredLyricsProvider.LRCLIB -> LrcLibLyricsProvider
        PreferredLyricsProvider.KUGOU -> KuGouLyricsProvider
        PreferredLyricsProvider.SIMPMUSIC -> SimpMusicLyricsProvider
        PreferredLyricsProvider.UNISON -> UnisonLyricsProvider
    }

/**
 * Asks the lyrics providers. The best answer wins: word-synced before line-synced before plain
 * text, and among equals the provider that comes first in the user's order.
 *
 * [beforeAsking] runs before any provider is asked (it hands the app's network settings on).
 * Tests pass their own [providers].
 */
class LyricsHelper(
    private val settings: SettingsStore,
    private val providers: List<LyricsProvider> = AllLyricsProviders,
    private val beforeAsking: () -> Unit = {},
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val cacheLock = Any()
    private var cacheGeneration = 0L
    private val cache =
        object : LruCache<RequestKey, CachedResults>(SEARCH_CACHE_BYTES) {
            override fun sizeOf(
                key: RequestKey,
                value: CachedResults,
            ): Int =
                value.results
                    .sumOf { it.lyrics.length.toLong() * 2L }
                    .coerceIn(1L, Int.MAX_VALUE.toLong())
                    .toInt()
        }
    private val singleLyricsCache =
        object : LruCache<RequestKey, String>(SINGLE_CACHE_BYTES) {
            override fun sizeOf(
                key: RequestKey,
                value: String,
            ): Int = (value.length.toLong() * 2L).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        }
    private val inFlight = mutableMapOf<RequestKey, CompletableDeferred<String>>()
    private val providerPermits = Semaphore(MAX_CONCURRENT_PROVIDERS)

    /** The best lyrics for [song], or [LYRICS_NOT_FOUND]. */
    suspend fun getLyrics(
        song: LyricsSong,
        preferredProviderOnly: Boolean = false,
        forceRefresh: Boolean = false,
    ): String =
        withContext(Dispatchers.IO) {
            val ordered = orderedProviders()
            val asked = if (preferredProviderOnly) ordered.take(1) else ordered
            val request = RequestKey(song, asked.map { it.name })
            if (forceRefresh) invalidateCache(request)
            getOrFetchLyrics(request, asked)
        }

    private suspend fun getOrFetchLyrics(
        request: RequestKey,
        asked: List<LyricsProvider>,
    ): String {
        while (true) {
            currentCoroutineContext().ensureActive()
            val candidate = CompletableDeferred<String>()
            val generation: Long
            val shared: CompletableDeferred<String>
            synchronized(cacheLock) {
                singleLyricsCache[request]?.let { return it }
                generation = cacheGeneration
                shared = inFlight.getOrPut(request) { candidate }
            }
            if (shared !== candidate) {
                try {
                    return shared.await()
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    continue
                }
            }

            try {
                beforeAsking()
                val lyrics = fetchPriorityLyrics(asked, request.song)
                currentCoroutineContext().ensureActive()
                synchronized(cacheLock) {
                    if (generation == cacheGeneration && lyrics != LYRICS_NOT_FOUND) {
                        singleLyricsCache.put(request, lyrics)
                    }
                }
                shared.complete(lyrics)
                return lyrics
            } catch (e: Throwable) {
                synchronized(cacheLock) {
                    if (inFlight[request] === shared) inFlight.remove(request)
                }
                shared.completeExceptionally(e)
                throw e
            } finally {
                synchronized(cacheLock) {
                    if (inFlight[request] === shared) inFlight.remove(request)
                }
            }
        }
    }

    /** Every answer of every provider, as each arrives. */
    suspend fun getAllLyrics(
        song: LyricsSong,
        forceRefresh: Boolean = false,
        callback: (LyricsResult) -> Unit,
    ): Unit =
        withContext(Dispatchers.IO) {
            val asked = orderedProviders()
            val request = RequestKey(song, asked.map { it.name })
            if (forceRefresh) invalidateCache(request)
            val generation: Long
            val cached: CachedResults?
            synchronized(cacheLock) {
                generation = cacheGeneration
                cached = cache[request]?.takeIf { clock() < it.expiresAt }
            }
            if (cached != null) {
                cached.results.forEach(callback)
                return@withContext
            }
            beforeAsking()

            val results = mutableListOf<IndexedLyrics>()
            coroutineScope {
                val channel = Channel<IndexedLyrics>(Channel.UNLIMITED)
                val producer =
                    launch {
                        try {
                            supervisorScope {
                                asked.forEachIndexed { index, provider ->
                                    launch {
                                        providerPermits.withPermit {
                                            try {
                                                val completed =
                                                    withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                                                        provider.getAllLyrics(
                                                            song.id, song.title, song.artists, song.album, song.duration,
                                                        ) { lyrics ->
                                                            channel.trySend(IndexedLyrics(index, LyricsResult(provider.name, lyrics)))
                                                        }
                                                        currentCoroutineContext().ensureActive()
                                                        true
                                                    }
                                                if (completed == null) logTimeout(provider)
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                logFailure(provider, e)
                                            }
                                        }
                                    }
                                }
                            }
                        } finally {
                            channel.close()
                        }
                    }
                try {
                    for (result in channel) {
                        val normalized =
                            withContext(Dispatchers.Default) {
                                LrcParser.lyricsOrNotFound(result.result.lyrics)
                            }
                        if (normalized == LYRICS_NOT_FOUND) continue
                        val entry = result.copy(result = result.result.copy(lyrics = normalized))
                        if (results.any { it.result == entry.result }) continue
                        results += entry
                        callback(entry.result)
                    }
                } finally {
                    producer.cancel()
                    channel.cancel()
                }
            }
            if (results.isNotEmpty()) {
                synchronized(cacheLock) {
                    if (generation == cacheGeneration) {
                        cache.put(
                            request,
                            CachedResults(
                                results.sortedBy { it.index }.map { it.result },
                                clock() + SEARCH_CACHE_TTL_MS,
                            ),
                        )
                    }
                }
            }
        }

    private suspend fun fetchPriorityLyrics(
        asked: List<LyricsProvider>,
        song: LyricsSong,
    ): String =
        supervisorScope {
            if (asked.isEmpty()) return@supervisorScope LYRICS_NOT_FOUND
            val pending =
                asked
                    .mapIndexed { index, provider ->
                        async(Dispatchers.IO) {
                            providerPermits.withPermit {
                                fetchProviderLyrics(provider, song)?.let { lyrics ->
                                    withContext(Dispatchers.Default) {
                                        Candidate(index, lyrics, lyricsQuality(lyrics))
                                    }
                                }
                            }
                        }
                    }.toMutableList()
            val jobs = pending.toList()
            val completed = BooleanArray(asked.size)
            var best: Candidate? = null
            var deadline = clock() + FETCH_TIMEOUT_MS
            try {
                while (pending.isNotEmpty()) {
                    val remaining = deadline - clock()
                    if (remaining <= 0L) break
                    val (finished, result) =
                        withTimeoutOrNull(remaining) {
                            select<Pair<Deferred<Candidate?>, Candidate?>> {
                                pending.forEach { deferred ->
                                    deferred.onAwait { deferred to it }
                                }
                            }
                        } ?: break
                    completed[jobs.indexOf(finished)] = true
                    pending.remove(finished)
                    if (result != null) {
                        val previous = best
                        if (previous == null || result.quality > previous.quality ||
                            (result.quality == previous.quality && result.index < previous.index)
                        ) {
                            best = result
                        }
                        val grace =
                            if (best?.quality == WORD_SYNCED_QUALITY) {
                                PROVIDER_PRIORITY_GRACE_MS
                            } else {
                                QUALITY_GRACE_MS
                            }
                        deadline = minOf(deadline, clock() + grace)
                    }
                    val selected = best
                    if (selected?.quality == WORD_SYNCED_QUALITY &&
                        (0 until selected.index).all { completed[it] }
                    ) {
                        break
                    }
                }
                best?.lyrics ?: LYRICS_NOT_FOUND
            } finally {
                jobs.forEach { it.cancel() }
            }
        }

    private suspend fun fetchProviderLyrics(
        provider: LyricsProvider,
        song: LyricsSong,
    ): String? =
        try {
            val result =
                withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                    provider
                        .getLyrics(song.id, song.title, song.artists, song.album, song.duration)
                        .also { currentCoroutineContext().ensureActive() }
                }
            if (result == null) {
                logTimeout(provider)
                null
            } else {
                result.fold(
                    onSuccess = { lyrics ->
                        withContext(Dispatchers.Default) {
                            LrcParser.lyricsOrNotFound(lyrics).takeIf { it != LYRICS_NOT_FOUND }
                        }
                    },
                    onFailure = {
                        if (it is CancellationException) throw it
                        logFailure(provider, it)
                        null
                    },
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logFailure(provider, e)
            null
        }

    private fun lyricsQuality(lyrics: String): Int =
        when {
            LrcParser.hasWordSyncedLyrics(lyrics) -> WORD_SYNCED_QUALITY
            LrcParser.isTtml(lyrics) || LrcParser.isLineSyncedLrc(lyrics) -> 1
            else -> 0
        }

    private fun logTimeout(provider: LyricsProvider) {
        Log.w(TAG, "Lyrics request timed out: ${provider.name}")
    }

    /** Only the kind of failure: a message can hold the whole address asked, song name and all. */
    private fun logFailure(
        provider: LyricsProvider,
        error: Throwable,
    ) {
        Log.i(TAG, "No lyrics from ${provider.name} (${error.javaClass.simpleName})")
    }

    /** The providers to ask: the user's order first, switched-off ones left out. */
    internal suspend fun orderedProviders(): List<LyricsProvider> {
        val preferences = settings.data.first()
        val userOrdered =
            deserializeLyricsProviderOrder(preferences[LyricsProviderOrderKey])
                .map { it.provider() }
                .filter { it in providers }
        val rest = providers.filterNot { it in userOrdered }
        return (userOrdered + rest).distinct().filter { provider ->
            provider.enabledKey?.let { preferences[it] } ?: true
        }
    }

    fun clearCache() {
        synchronized(cacheLock) {
            cacheGeneration++
            cache.evictAll()
            singleLyricsCache.evictAll()
            inFlight.clear()
        }
    }

    private fun invalidateCache(request: RequestKey) {
        synchronized(cacheLock) {
            cacheGeneration++
            cache.remove(request)
            singleLyricsCache.remove(request)
            inFlight.remove(request)
        }
    }

    private data class RequestKey(
        val song: LyricsSong,
        val providers: List<String>,
    )

    private data class CachedResults(
        val results: List<LyricsResult>,
        val expiresAt: Long,
    )

    private data class IndexedLyrics(
        val index: Int,
        val result: LyricsResult,
    )

    private data class Candidate(
        val index: Int,
        val lyrics: String,
        val quality: Int,
    )

    companion object {
        private const val TAG = "lyrics"
        private const val SEARCH_CACHE_BYTES = 8 * 1024 * 1024
        private const val SINGLE_CACHE_BYTES = 4 * 1024 * 1024
        private const val MAX_CONCURRENT_PROVIDERS = 6
        private const val FETCH_TIMEOUT_MS = 12_000L
        private const val PROVIDER_TIMEOUT_MS = 8_000L
        private const val QUALITY_GRACE_MS = 1_500L
        private const val PROVIDER_PRIORITY_GRACE_MS = 350L
        private const val SEARCH_CACHE_TTL_MS = 120_000L
        private const val WORD_SYNCED_QUALITY = 2
    }
}

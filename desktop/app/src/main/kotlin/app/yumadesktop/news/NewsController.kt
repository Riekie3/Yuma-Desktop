/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */
// Ported from app/src/main/kotlin/moe/rukamori/archivetune/repository/NewsRepository.kt
// and ui/screens/news/NewsViewModel.kt @ 525b6cf
package app.yumadesktop.news

import app.yumadesktop.online.Load
import app.yumadesktop.online.PageLoader
import app.yumadesktop.settings.NewsLastReadKey
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Where the announcements come from. Every call throws when it fails. */
interface NewsApi {
    suspend fun items(): List<NewsItem>

    /** The text of one announcement, in Markdown. */
    suspend fun content(id: String): String
}

/** The feed the Android app reads: files of a public repository, nothing sent along. */
class GitHubNewsApi(
    private val calls: Call.Factory,
    private val base: String = BASE_URL,
) : NewsApi {
    private val json =
        Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

    override suspend fun items(): List<NewsItem> = json.decodeFromString<List<NewsItem>>(get("metadata.json"))

    override suspend fun content(id: String): String {
        // The id comes from the feed: it names a file there, never another address.
        require(id.matches(FILE_NAME)) { "Not a file name" }
        return get("content/$id")
    }

    private suspend fun get(path: String): String =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(base + path).cacheControl(CacheControl.FORCE_NETWORK).build()
            calls.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val source = response.body?.source() ?: throw IOException("No answer")
                if (source.request(MAX_BYTES + 1)) throw IOException("Too large")
                source.readUtf8()
            }
        }

    companion object {
        const val BASE_URL = "https://raw.githubusercontent.com/MuwMx/yuma_news/main/"
        private const val MAX_BYTES = 1_000_000L
        private val FILE_NAME = Regex("[A-Za-z0-9_-][A-Za-z0-9._ -]{0,127}")
    }
}

/** The announcements: read once when first asked for, and which of them are new. */
class NewsController(
    private val api: NewsApi,
    private val settings: SettingsStore,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    /** Newest first. */
    val feed: PageLoader<List<NewsItem>> by lazy {
        PageLoader(scope, "news") { api.items().sortedByDescending { it.timestamp } }
    }

    private val articles = ConcurrentHashMap<String, PageLoader<String>>()

    fun article(id: String): PageLoader<String> = articles.getOrPut(id) { PageLoader(scope, "article") { api.content(id) } }

    /** True while something is newer than what was last looked at. */
    val unread: Flow<Boolean>
        get() =
            combine(feed.state, settings.data.map { it[NewsLastReadKey] ?: 0L }) { state, readUpTo ->
                val newest = (state as? Load.Ready)?.value?.maxOfOrNull { it.timestamp }
                newest != null && newest > readUpTo
            }.distinctUntilChanged()

    fun markAllRead() {
        val newest = (feed.state.value as? Load.Ready)?.value?.maxOfOrNull { it.timestamp } ?: return
        scope.launch { settings.set(NewsLastReadKey, newest) }
    }

    override fun close() = scope.cancel()
}

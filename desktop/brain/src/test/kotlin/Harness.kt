/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import app.yumadesktop.brain.topics.SpotifyReader
import app.yumadesktop.news.NewsApi
import app.yumadesktop.online.OnlineApi
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.search.SearchSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import re.muwmix.yuma.innertube.models.SongItem
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** A brain with a pretend player and no internet, and the messages it sends. */
internal class Harness(
    private val data: File,
    appData: String? = System.getenv("APPDATA"),
    onlineApi: OnlineApi? = null,
    searchSource: SearchSource? = null,
    newsApi: NewsApi? = null,
    spotifySongs: SpotifyReader? = null,
    spotifySearch: (suspend (String) -> List<SongItem>)? = null,
    overrides: org.koin.core.module.Module? = null,
    connected: () -> Boolean = { true },
    resumeStepMs: Long = 3_000,
) : AutoCloseable {
    private val events = LinkedBlockingQueue<JsonObject>()
    val engines = CopyOnWriteArrayList<FakeEngine>()
    val streams = FakeStreams()

    /** What "Windows" is set to; send "system_theme" after changing it. */
    @Volatile
    var systemDark = false
    val core =
        BrainCore(
            emit = { events.put(wireJson.parseToJsonElement(it.decodeToString()).jsonObject) },
            hooks =
                Hooks(
                    appData = appData,
                    online = false,
                    streams = streams,
                    engine = { FakeEngine().also { engines.add(it) } },
                    systemDark = { systemDark },
                    connected = connected,
                    resumeStepMs = resumeStepMs,
                    onlineApi = onlineApi,
                    searchSource = searchSource,
                    newsApi = newsApi,
                    spotifySongs = spotifySongs,
                    spotifySearch = spotifySearch,
                    overrides = overrides,
                ),
        )

    fun options(
        data: String = this.data.path,
        silent: Boolean = true,
    ): ByteArray =
        wireJson
            .encodeToString(StartOptions.serializer(), StartOptions(data = data, version = "2.0.0", silent = silent, dev = true))
            .encodeToByteArray()

    fun call(json: String) = core.call(json.encodeToByteArray())

    /** The next message [wanted]; others in between are dropped. */
    fun await(
        timeoutMs: Long = 20_000,
        wanted: (JsonObject) -> Boolean,
    ): JsonObject {
        val end = System.currentTimeMillis() + timeoutMs
        while (true) {
            val left = end - System.currentTimeMillis()
            val next = events.poll(left.coerceAtLeast(1), TimeUnit.MILLISECONDS) ?: error("No such message arrived")
            if (wanted(next)) return next
        }
    }

    fun drain(waitMs: Long = 200): List<JsonObject> {
        Thread.sleep(waitMs)
        return generateSequence { events.poll() }.toList()
    }

    /** Starts and returns the value of "ready". */
    fun start(): JsonObject {
        core.start(options())
        return await { "ready" in it || "failed" in it }["ready"]?.jsonObject ?: error("The brain did not start")
    }

    override fun close() {
        if (core.app == null) return
        call("""{"do":"stop"}""")
        await { "stopped" in it }
    }
}

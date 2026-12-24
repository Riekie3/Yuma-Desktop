/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import app.yumadesktop.account.AccountStore
import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.network.AppNetwork
import app.yumadesktop.platform.AppPaths
import app.yumadesktop.platform.Dpapi
import app.yumadesktop.player.MpvPlayerEngine
import app.yumadesktop.player.PlayerEngine
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.stream.OkHttpStreamProbe
import app.yumadesktop.stream.StreamResolver
import app.yumadesktop.ui.language.AppLanguages
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import re.muwmix.yuma.innertube.SearchFilter
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.innertube.models.SongItem

/**
 * The doors of the bridge. [start] and [call] come from Rust and return at once; [event] goes
 * to Rust and may be called from any thread. Everything is UTF-8 text in a byte array, because
 * JNI's own strings use a different encoding that breaks emoji.
 */
object Brain {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var settings: SettingsStore
    private lateinit var network: AppNetwork
    private lateinit var session: YouTubeSession
    private lateinit var streams: StreamResolver
    private var player: PlayerEngine? = null

    @JvmStatic
    external fun event(utf8: ByteArray)

    @JvmStatic
    fun start(options: ByteArray) =
        guarded {
            System.setProperty("yuma.dataDir", options.decodeToString())
            val paths = AppPaths.resolve().also { it.createDirectories() }
            settings = SettingsStore(paths.settingsFile)
            network = AppNetwork()
            session = YouTubeSession(settings, AppLanguages.system, AccountStore(paths.accounts))
            streams = StreamResolver(session, paths.cache, probe = OkHttpStreamProbe { network.client })
            send("ready")
        }

    @JvmStatic
    fun call(utf8: ByteArray) =
        guarded {
            val text = utf8.decodeToString()
            when (text.substringBefore(' ')) {
                "echo" -> send(text)
                "secret" -> {
                    val extra = byteArrayOf(1)
                    send("secret " + Dpapi.unprotect(Dpapi.protect("ok ✓".encodeToByteArray(), extra), extra).decodeToString())
                }
                "database" -> send("database ${MusicDatabase.open(AppPaths.resolve().db).javaClass.simpleName}")
                "play" -> {
                    session.prepare()
                    val found = YouTube.search(text.substringAfter(' '), SearchFilter.FILTER_SONG).getOrThrow()
                    val song = found.items.filterIsInstance<SongItem>().first()
                    val stream = streams.resolve(song.id)
                    val engine = player ?: MpvPlayerEngine.create("null").also { player = it } // "null": silent
                    engine.load(stream.url, stream.headers)
                    send("play started")
                }
                "where" -> send("where ${player?.status?.value} ${player?.positionMs?.value} ms")
                else -> error("Unknown command")
            }
        }

    /** No exception may cross the border: Rust gets a message instead. */
    private fun guarded(work: suspend () -> Unit) {
        scope.launch {
            runCatching { work() }.onFailure { send("failed ${it.javaClass.simpleName}: ${it.message?.substringBefore('?')}") }
        }
    }

    private fun send(text: String) = event(text.encodeToByteArray())
}

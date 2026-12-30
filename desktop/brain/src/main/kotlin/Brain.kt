/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import app.yumadesktop.account.BrowserWindows
import app.yumadesktop.brain.topics.Topics
import app.yumadesktop.brain.topics.settingsValue
import app.yumadesktop.platform.AppPaths
import app.yumadesktop.platform.Log
import app.yumadesktop.platform.RotatingFileLog
import app.yumadesktop.platform.uses24HourClock
import app.yumadesktop.player.MpvLibrary
import app.yumadesktop.player.PlayerController
import app.yumadesktop.ui.language.AppLanguages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File

private const val TAG = "brain"

/**
 * The doors of the bridge. [start] and [call] come from Rust and return at once; [event] goes
 * to Rust and may be called from any thread. Everything is UTF-8 text in a byte array, because
 * JNI's own strings use a different encoding that breaks emoji.
 */
object Brain {
    private val core by lazy { BrainCore(::event) }

    @JvmStatic
    external fun event(utf8: ByteArray)

    @JvmStatic
    fun start(options: ByteArray) {
        core.start(options)
    }

    @JvmStatic
    fun call(utf8: ByteArray) {
        core.call(utf8)
    }
}

/** True for the data folder of the installed app, and for anything inside it. */
internal fun isRealData(
    data: String,
    appData: String?,
): Boolean {
    if (data.isBlank()) return true // blank means "the usual place"
    val base = appData?.takeIf { it.isNotBlank() } ?: (System.getProperty("user.home") + "\\AppData\\Roaming")
    val real = File(File(base).canonicalFile, AppPaths.DIR_NAME).path.lowercase()
    val asked = File(data).canonicalFile.path.lowercase()
    return asked == real || asked.startsWith(real + File.separator)
}

/**
 * The brain behind [Brain], with the way out as a parameter so that tests can listen. Messages
 * are handled one after the other in the order they came.
 */
internal class BrainCore(
    private val emit: (ByteArray) -> Unit,
    private val hooks: Hooks = Hooks(),
) {
    private sealed interface Incoming {
        class Start(val options: ByteArray) : Incoming

        class Message(val utf8: ByteArray) : Incoming
    }

    private val inbox = Channel<Incoming>(Channel.UNLIMITED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Set between a successful start and stop. */
    @Volatile
    var app: App? = null
        private set

    /** What the window watches and asks; there while [app] is. */
    @Volatile
    var topics: Topics? = null
        private set

    init {
        scope.launch {
            for (incoming in inbox) {
                // No exception may cross the border or end this loop.
                try {
                    when (incoming) {
                        is Incoming.Start -> open(incoming.options)
                        is Incoming.Message -> handle(incoming.utf8)
                    }
                } catch (error: CancellationException) {
                    Log.w(TAG, "A message was cancelled")
                } catch (error: Throwable) {
                    // A message that could not be read is quoted in the error, and it may hold a
                    // cookie or a password: then only the kind of error is kept. Any other text can
                    // hold an address: only the part before any "?" is kept.
                    val why = if (error is SerializationException) "" else ": " + error.message?.substringBefore('?')?.take(200)
                    Log.w(TAG, "A message failed: ${error.javaClass.simpleName}$why")
                }
            }
        }
    }

    fun start(options: ByteArray) {
        inbox.trySend(Incoming.Start(options))
    }

    fun call(utf8: ByteArray) {
        inbox.trySend(Incoming.Message(utf8))
    }

    private fun fail(code: String) = emit.send(FailedEvent.serializer(), FailedEvent(Failure(code)))

    private suspend fun open(bytes: ByteArray) {
        if (app != null) {
            Log.w(TAG, "Started twice: the second start is ignored")
            return
        }
        AppLanguages.system // remember Windows' language before anything changes Java's default
        val options =
            runCatching { wireJson.decodeFromString(StartOptions.serializer(), bytes.decodeToString()) }
                .getOrElse {
                    Log.e(TAG, "The start options could not be read: ${it.javaClass.simpleName}")
                    return fail("BAD_OPTIONS")
                }
        if (options.dev && isRealData(options.data, hooks.appData)) {
            Log.e(TAG, "A development build may not use the data folder of the installed app")
            return fail("REAL_DATA_FOLDER")
        }
        try {
            val paths = AppPaths.resolve(override = options.data, appData = hooks.appData, browser = null)
            paths.createDirectories()
            Log.install(RotatingFileLog(paths.logs))
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                Log.e("crash", "Uncaught error on thread ${thread.name}", error)
                Log.flush()
            }
            Log.i(TAG, "Brain ${options.version} starting (Java ${System.getProperty("java.version")}), data folder ${paths.root}")
            if (options.libmpv.isNotBlank()) System.setProperty("yuma.libmpvDir", options.libmpv)
            val playerDll = MpvLibrary.folder()?.resolve(MpvLibrary.DLL_NAME)
            Log.i(TAG, "Player library: ${playerDll ?: "system search path"} (found: ${playerDll?.isFile})")
            // The sign-in browser and the token page are the window's; asked for through "need".
            val windows =
                BrowserWindows(options.webview2) { kind, value -> (topics ?: error("Nothing runs")).need(kind, value) }
            val started = App.start(options, paths, hooks, windows)
            app = started
            topics = Topics(started, emit, options.dev)
            ready(started)
        } catch (error: Throwable) {
            Log.e(TAG, "The brain could not start", error)
            app?.close()
            app = null
            topics = null
            fail("START")
        }
    }

    /** Everything the first picture needs. */
    private suspend fun ready(app: App) {
        val player = app.koin.get<PlayerController>()
        emit.send(
            ReadyEvent.serializer(),
            ReadyEvent(
                ReadyValue(
                    needsSetup = app.needsSetup,
                    clock24 = uses24HourClock(),
                    settings = settingsValue(app.settings.data.first()),
                    theme = app.theme.first(),
                    queue = player.savedQueue(),
                ),
            ),
        )
    }

    private suspend fun handle(utf8: ByteArray) {
        val message: JsonObject = wireJson.parseToJsonElement(utf8.decodeToString()).jsonObject
        val running = topics
        when {
            "do" in message -> command(wireJson.decodeFromJsonElement(Command.serializer(), message))
            running == null -> Log.w(TAG, "A message while nothing runs: ${message.keys}")
            "watch" in message -> running.watch(wireJson.decodeFromJsonElement(Watch.serializer(), message))
            "unwatch" in message -> running.unwatch(wireJson.decodeFromJsonElement(Unwatch.serializer(), message).unwatch)
            "ask" in message -> running.ask(wireJson.decodeFromJsonElement(Ask.serializer(), message))
            else -> Log.w(TAG, "An unknown message with ${message.keys}")
        }
    }

    private suspend fun command(command: Command) {
        when (command) {
            Command.Stop -> close()
            Command.Shown -> app?.shown() ?: Log.w(TAG, "\"shown\" before a start")
            else -> topics?.command(command) ?: Log.w(TAG, "A command while nothing runs")
        }
    }

    /** Harmless when nothing runs, so closing twice or before "ready" does no harm. */
    private suspend fun close() {
        try {
            app?.let {
                Log.i(TAG, "Brain closing")
                app = null
                topics = null
                it.close()
                Log.close()
            }
        } finally {
            // Whatever went wrong above: the window waits for this.
            emit.send(StoppedEvent.serializer(), StoppedEvent())
        }
    }
}

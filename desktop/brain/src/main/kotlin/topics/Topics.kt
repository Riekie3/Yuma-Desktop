/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain.topics

import app.yumadesktop.brain.AnswerErrorEvent
import app.yumadesktop.brain.AnswerEvent
import app.yumadesktop.brain.App
import app.yumadesktop.brain.AllSongs
import app.yumadesktop.brain.Ask
import app.yumadesktop.brain.AskFailed
import app.yumadesktop.brain.ServiceAsk
import app.yumadesktop.brain.ServiceCommand
import app.yumadesktop.brain.ServiceWatch
import app.yumadesktop.brain.ClockValue
import app.yumadesktop.brain.CoverAsk
import app.yumadesktop.brain.CoverCommand
import app.yumadesktop.brain.Command
import app.yumadesktop.brain.EchoValue
import app.yumadesktop.brain.EditOnlinePlaylist
import app.yumadesktop.brain.LibraryCommand
import app.yumadesktop.brain.LibraryWatch
import app.yumadesktop.brain.NeedEvent
import app.yumadesktop.brain.NoticeValue
import app.yumadesktop.brain.PageCommand
import app.yumadesktop.brain.PageWatch
import app.yumadesktop.brain.PageSongsValue
import app.yumadesktop.brain.PlayerCommand
import app.yumadesktop.brain.PlayerWatch
import app.yumadesktop.brain.SavedPlaylistValue
import app.yumadesktop.brain.SettingsValue
import app.yumadesktop.brain.Storm
import app.yumadesktop.brain.StormEvent
import app.yumadesktop.brain.ThemeValue
import app.yumadesktop.brain.TopicEvent
import app.yumadesktop.brain.Watch
import app.yumadesktop.brain.checkPoToken
import app.yumadesktop.brain.send
import app.yumadesktop.brain.wireJson
import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.platform.Log
import app.yumadesktop.settings.AppLanguageKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "brain"

/** A topic sends at most one value in this time; the last one always arrives. */
private const val JOIN_MS = 50L

/** How long after a list or page has closed Java gives its memory back. */
private const val TIDY_AFTER_MS = 3_000L

/**
 * What the window watches and asks. Lives from start to stop. [watch] and [unwatch] are only
 * called from the one loop that reads the window's messages.
 */
internal class Topics(
    private val app: App,
    private val out: (ByteArray) -> Unit,
    private val dev: Boolean,
) {
    private val watching = HashMap<Int, Job>()

    /** Of these, the ones that can be big: a list of the library, a page. */
    private val big = HashSet<Int>()
    private var tidying: Job? = null

    /** Topics being collected right now (checked by tests). */
    val collectors = AtomicInteger()

    private val notices = NoticeBook()
    private val playerTopics = PlayerTopics(app)
    private val pageTopics = PageTopics(app)
    private val library = LibraryTopics(app, out, collectors)
    private val services = ServiceTopics(app, out, collectors)
    private val covers = CoverTopics(app, out, services::storageChanged)
    private val echo = MutableStateFlow("")
    private val needs = ConcurrentHashMap<Int, CompletableDeferred<JsonElement>>()
    private val nextNeed = AtomicInteger()

    fun watch(watch: Watch) {
        stop(watch.sub) // a number used again starts afresh
        tidying?.cancel() // not in the middle of showing the next page
        if (watch is LibraryWatch || watch is PageWatch) big += watch.sub
        if (watch is Watch.Notices) return watchNotices(watch.sub)
        if (watch is LibraryWatch) {
            watching[watch.sub] = library.watch(watch)
            return
        }
        if (watch is ServiceWatch) {
            watching[watch.sub] = services.watch(watch)
            return
        }
        val values: Flow<JsonElement> =
            when (watch) {
                is Watch.Echo -> echo.map { json(EchoValue.serializer(), EchoValue(it)) }
                is Watch.Clock ->
                    flow {
                        for (n in 1..watch.count) {
                            emit(json(ClockValue.serializer(), ClockValue(n)))
                            delay(watch.everyMs.toLong())
                        }
                    }
                is Watch.Settings -> app.settings.data.map { json(SettingsValue.serializer(), settingsValue(it)) }
                is Watch.Theme -> app.theme.map { json(ThemeValue.serializer(), it) }
                is Watch.Notices, is LibraryWatch, is ServiceWatch -> return
                is PlayerWatch -> playerTopics.values(watch)
                is PageWatch -> pageTopics.values(watch)
            }
        watching[watch.sub] =
            app.scope.launch {
                values
                    .onStart { collectors.incrementAndGet() }
                    .onCompletion { collectors.decrementAndGet() }
                    .distinctUntilChanged()
                    .conflate() // while waiting below, only the newest value is kept
                    .collect {
                        out.send(TopicEvent.serializer(), TopicEvent(watch.sub, it))
                        delay(JOIN_MS)
                    }
            }
    }

    /** Not a value that changes but things that happen: none is left out or joined. */
    private fun watchNotices(sub: Int) {
        watching[sub] =
            // Undispatched: listening before the next message is read, so nothing slips by.
            app.scope.launch(start = CoroutineStart.UNDISPATCHED) {
                app.koin
                    .get<Notices>()
                    .messages
                    .onStart { collectors.incrementAndGet() }
                    .onCompletion { collectors.decrementAndGet() }
                    .collect { out.send(TopicEvent.serializer(), TopicEvent(sub, json(NoticeValue.serializer(), notices.value(it)))) }
            }
    }

    fun unwatch(sub: Int) {
        if (stop(sub)) tidySoon()
    }

    /** True when it was watched and can have been big. */
    private fun stop(sub: Int): Boolean {
        val was = watching.remove(sub)
        was?.cancel()
        return big.remove(sub) && was != null
    }

    /**
     * Java keeps the memory of a closed list until it runs out of room, and gives it back to
     * Windows only after a full clean-up. That stops Java for some hundredths of a second, never
     * the window or the sound.
     */
    private fun tidySoon() {
        tidying?.cancel()
        tidying =
            app.scope.launch {
                delay(TIDY_AFTER_MS)
                System.gc()
            }
    }

    fun ask(ask: Ask) {
        if (ask is CoverAsk) return covers.ask(ask)
        app.scope.launch {
            try {
                val answer =
                    when (ask) {
                        is Ask.Echo -> json(EchoValue.serializer(), EchoValue(ask.text))
                        is Ask.TestFail -> error("Asked to fail")
                        is AllSongs -> json(PageSongsValue.serializer(), PageSongsValue(pageTopics.allSongs(ask.page)))
                        is EditOnlinePlaylist -> json(SavedPlaylistValue.serializer(), pageTopics.editOnlinePlaylist(ask.id))
                        is ServiceAsk -> services.ask(ask)
                        is CoverAsk -> return@launch // answered above
                    }
                out.send(AnswerEvent.serializer(), AnswerEvent(ask.req, answer))
            } catch (error: CancellationException) {
                throw error
            } catch (error: AskFailed) {
                out.send(AnswerErrorEvent.serializer(), AnswerErrorEvent(ask.req, error.code))
            } catch (error: Exception) {
                Log.w(TAG, "A question failed: ${error.javaClass.simpleName}")
                out.send(AnswerErrorEvent.serializer(), AnswerErrorEvent(ask.req, "UNKNOWN"))
            }
        }
    }

    /** Asks the window to do something only it can do, and waits for its reply. */
    suspend fun need(
        kind: String,
        value: JsonElement,
    ): JsonElement {
        val req = nextNeed.incrementAndGet()
        val reply = CompletableDeferred<JsonElement>()
        needs[req] = reply
        return try {
            out.send(NeedEvent.serializer(), NeedEvent(kind, req, value))
            reply.await()
        } finally {
            needs.remove(req)
        }
    }

    /** Every command except "stop" and "shown". */
    fun command(command: Command) {
        val test =
            command is Command.TestStorm || command is Command.TestFail || command is Command.TestGc ||
                command is Command.TestNeed || command is Command.TestNotice || command is Command.TestPoToken
        if (test && !dev) {
            Log.w(TAG, "A test command is only for development builds")
            return
        }
        when (command) {
            Command.Stop, Command.Shown -> Unit // handled by the brain itself
            is PlayerCommand -> playerTopics.command(command)
            is PageCommand -> pageTopics.command(command)
            is Command.Reply -> needs[command.req]?.complete(command.v) // a late reply is dropped
            is Command.Echo -> echo.value = command.text
            is Command.Set -> set(mapOf(command.key to command.value))
            is Command.SetAll -> set(command.values)
            is LibraryCommand -> library.command(command)
            is ServiceCommand -> services.command(command)
            is CoverCommand -> covers.command(command)
            is Command.Seed -> {
                val color = command.color?.let { parseColor(it) }
                if (command.color != null && color == null) Log.w(TAG, "\"seed\" was not a colour")
                app.coverColor.value = color
            }
            Command.SystemTheme -> app.lookAtSystemTheme()
            Command.Resumed -> app.resumed()
            is Command.NoticeAction -> notices.act(command.n)
            is Command.TestNotice -> app.koin.get<Notices>().show(Notice.SongSkipped(command.title))
            is Command.TestStorm ->
                repeat(command.threads) { thread ->
                    Thread { repeat(command.count) { out.send(StormEvent.serializer(), StormEvent(Storm(thread, it))) } }.start()
                }
            Command.TestFail -> error("Asked to fail")
            is Command.TestPoToken -> app.scope.launch { checkPoToken(app, command.query) }
            is Command.TestGc ->
                app.scope.launch {
                    repeat(command.times) {
                        ensureActive() // "stop" must not wait for the rest
                        System.gc()
                    }
                    out.send(StormEvent.serializer(), StormEvent(Storm(0, command.times))) // done
                }
            is Command.TestNeed ->
                app.scope.launch {
                    val reply = need("echo", json(EchoValue.serializer(), EchoValue(command.text)))
                    echo.value = reply.jsonObject["text"]?.jsonPrimitive?.content.orEmpty()
                }
        }
    }

    /** One edit for all: half a proxy must not be used. */
    private fun set(values: Map<String, JsonElement>) {
        val changes =
            values.map { (name, value) ->
                when (val change = changeOf(name, value)) {
                    is Change.Refused -> return Log.w(TAG, "\"set $name\" refused: ${change.why}")
                    is Change.Save -> change.into
                }
            }
        values[AppLanguageKey.name]?.let { value ->
            app.useLanguage((value.takeUnless { it is JsonNull })?.jsonPrimitive?.content)
        }
        // Undispatched: takes its place in the line of saves at once, in the order asked.
        app.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            app.settings.edit { preferences -> changes.forEach { it(preferences) } }
        }
    }

    private fun <T> json(
        serializer: KSerializer<T>,
        value: T,
    ): JsonElement = wireJson.encodeToJsonElement(serializer, value)
}

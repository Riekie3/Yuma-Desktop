/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// Rebuilt from di/AppModule.kt and the start and stop parts of Main.kt. A change in either of
// those two files has to be made here too.
package app.yumadesktop.brain

import app.yumadesktop.account.AccountStore
import app.yumadesktop.account.BrowserRuntime
import app.yumadesktop.account.BrowserWindows
import app.yumadesktop.account.SignInController
import app.yumadesktop.brain.topics.SpotifyReader
import app.yumadesktop.brain.topics.themeValue
import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.download.DownloadEngine
import app.yumadesktop.download.DownloadExtras
import app.yumadesktop.download.DownloadStore
import app.yumadesktop.download.Downloads
import app.yumadesktop.download.OfflineStreamSource
import app.yumadesktop.download.ResolverDownloadStreams
import app.yumadesktop.download.SavedCovers
import app.yumadesktop.history.DatabaseHistoryStore
import app.yumadesktop.history.HistoryRecorder
import app.yumadesktop.history.historySettings
import app.yumadesktop.library.Library
import app.yumadesktop.lyrics.LyricsController
import app.yumadesktop.lyrics.LyricsHelper
import app.yumadesktop.lyrics.LyricsHttp
import app.yumadesktop.lyrics.LyricsPreloader
import app.yumadesktop.lyrics.language.LyricsTranslator
import app.yumadesktop.media.MediaSession
import app.yumadesktop.media.systemMediaControls
import app.yumadesktop.network.AppNetwork
import app.yumadesktop.network.NetworkWatcher
import app.yumadesktop.network.StreamRelay
import app.yumadesktop.news.GitHubNewsApi
import app.yumadesktop.news.NewsApi
import app.yumadesktop.news.NewsController
import app.yumadesktop.notice.Notices
import app.yumadesktop.online.HomeController
import app.yumadesktop.online.OnlineApi
import app.yumadesktop.online.OnlinePages
import app.yumadesktop.online.YouTubeOnlineApi
import app.yumadesktop.platform.AppPaths
import app.yumadesktop.settings.MaxImageCacheSizeKey
import app.yumadesktop.platform.Log
import app.yumadesktop.player.BlockedArtistEvictor
import app.yumadesktop.player.DislikeSkipper
import app.yumadesktop.player.EndlessQueue
import app.yumadesktop.player.MpvPlayerEngine
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.PlayerEngine
import app.yumadesktop.player.QueueFiller
import app.yumadesktop.player.QueuePersistence
import app.yumadesktop.player.SavedQueue
import app.yumadesktop.player.SleepTimer
import app.yumadesktop.player.toTrack
import app.yumadesktop.playlistcopy.InnerTubePlaylists
import app.yumadesktop.playlistcopy.PlaylistCopier
import app.yumadesktop.playlistcopy.PlaylistCopyController
import app.yumadesktop.playlistcopy.PlaylistCopyWriter
import app.yumadesktop.potoken.BrowserBotGuardFactory
import app.yumadesktop.potoken.GeneratorPoTokenSource
import app.yumadesktop.potoken.PoTokenGenerator
import app.yumadesktop.potoken.PoTokenKeys
import app.yumadesktop.potoken.poTokenSettings
import app.yumadesktop.scrobble.LastFmTarget
import app.yumadesktop.scrobble.ListenBrainzClient
import app.yumadesktop.scrobble.ListenBrainzTarget
import app.yumadesktop.scrobble.ScrobbleAccountStore
import app.yumadesktop.scrobble.ScrobbleServices
import app.yumadesktop.scrobble.Scrobbler
import app.yumadesktop.scrobble.scrobbleSettings
import app.yumadesktop.search.SearchController
import app.yumadesktop.search.SearchHistory
import app.yumadesktop.search.SearchSource
import app.yumadesktop.search.YouTubeSearchSource
import app.yumadesktop.settings.AppLanguageKey
import app.yumadesktop.settings.AutoLoadMoreKey
import app.yumadesktop.settings.OnboardingCompletedKey
import app.yumadesktop.settings.PersistentQueueKey
import app.yumadesktop.settings.SYSTEM_DEFAULT
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.sponsorblock.SponsorBlockRepository
import app.yumadesktop.sponsorblock.SponsorBlockSkipper
import app.yumadesktop.sponsorblock.segmentsToSkip
import app.yumadesktop.sponsorblock.sponsorBlockSettings
import app.yumadesktop.spotify.SpotifyAccountStore
import app.yumadesktop.spotify.SpotifyCoreWeb
import app.yumadesktop.spotify.SpotifyMatcher
import app.yumadesktop.spotify.SpotifySession
import app.yumadesktop.stream.OkHttpStreamProbe
import app.yumadesktop.stream.SettingsStreamSource
import app.yumadesktop.stream.StreamResolver
import app.yumadesktop.player.StreamSource
import app.yumadesktop.sync.RecentLikes
import app.yumadesktop.sync.SyncController
import app.yumadesktop.sync.SyncRecordStore
import app.yumadesktop.sync.YouTubeMusicApi
import app.yumadesktop.sync.YtmSync
import app.yumadesktop.sync.YtmWriteBack
import app.yumadesktop.ui.language.AppLanguages
import app.yumadesktop.ui.theme.themeSettings
import app.yumadesktop.update.GitHubUpdateApi
import app.yumadesktop.update.UpdateChecker
import app.yumadesktop.youtube.YouTubeSession
import app.yumadesktop.youtube.contentChoices
import com.sun.jna.Pointer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.KoinApplication
import org.koin.core.module.Module
import org.koin.core.module.dsl.onClose
import org.koin.core.module.dsl.withOptions
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import re.muwmix.yuma.innertube.SearchFilter
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.innertube.models.SongItem
import re.muwmix.yuma.innertube.models.WatchEndpoint
import java.io.File
import java.util.Locale

private const val TAG = "brain"

/** The cover in Windows' media overlay: `MediaSession.ThumbnailPx`. */
private const val MEDIA_COVER_PX = 300

/** After a sleep, this many looks for the network. */
private const val RESUME_LOOKS = 20

/** Stream addresses only work for the connection that asked: asks again, the song going on where it was. */
private fun reconnect(
    resolver: StreamResolver,
    player: PlayerController,
) {
    resolver.clear()
    player.reload()
}

/** How long "ready" waits for the saved queue. Only a damaged queue file takes this long. */
private const val RESTORE_WAIT_MS = 2_000L

/** What tests (and nothing else) put in place of the real thing. */
internal class Hooks(
    val appData: String? = System.getenv("APPDATA"),
    /** False: nothing is asked of the internet by itself (tests and scenarios). */
    val online: Boolean = System.getProperty("yuma.offline") != "true",
    val streams: StreamSource? = null,
    val engine: (() -> PlayerEngine)? = null,
    val systemDark: () -> Boolean = ::windowsIsDark,
    val connected: () -> Boolean = ::windowsIsConnected,
    /** After a sleep: how long between two looks for the network. */
    val resumeStepMs: Long = 3_000,
    val onlineApi: OnlineApi? = null,
    val searchSource: SearchSource? = null,
    val newsApi: NewsApi? = null,
    val spotifySongs: SpotifyReader? = null,
    /** Looks for a Spotify song on YouTube Music. */
    val spotifySearch: (suspend (String) -> List<SongItem>)? = null,
    /** Pretend services that take the place of the real ones. */
    val overrides: Module? = null,
)

/**
 * Everything that runs between "start" and "stop": the services, and the work `Main.kt` does
 * around them, in the same order.
 */
internal class App private constructor(
    private val options: StartOptions,
    val hooks: Hooks,
    private val koinApp: KoinApplication,
    val scope: CoroutineScope,
    /** The saved queue as it is about to be restored (after the content filter). */
    private val restoring: CompletableDeferred<SavedQueue>,
) {
    val koin = koinApp.koin
    val paths: AppPaths = koin.get()
    val settings: SettingsStore = koin.get()
    var needsSetup = false
        private set

    /** The colour the window read from the cover playing. */
    val coverColor = MutableStateFlow<Int?>(null)
    private val systemDark by lazy { MutableStateFlow(hooks.systemDark()) }

    /** The colours, again whenever a setting, the cover's colour or Windows' setting changes. */
    val theme by lazy { combine(settings.themeSettings, coverColor, systemDark, ::themeValue).distinctUntilChanged() }

    fun lookAtSystemTheme() {
        systemDark.value = hooks.systemDark()
    }

    private var resuming: Job? = null

    /**
     * The PC woke from sleep: the song is asked for again, from where it was. The network takes a
     * while to come back, so it is waited for.
     */
    fun resumed() {
        resuming?.cancel()
        resuming =
            scope.launch(Dispatchers.IO) {
                repeat(RESUME_LOOKS) {
                    delay(hooks.resumeStepMs)
                    if (hooks.connected()) {
                        Log.i("resume", "Awake again: reconnecting")
                        reconnect(koin.get(), koin.get())
                        return@launch
                    }
                }
                // Without a network a song from this PC just goes on; only the old addresses go.
                koin.get<StreamResolver>().clear()
            }
    }

    /** Java's default language, for dates, numbers and sorting, follows the app's language. */
    fun useLanguage(choice: String?) {
        Locale.setDefault(AppLanguages.localeOf(choice ?: SYSTEM_DEFAULT))
    }

    private var history: HistoryRecorder? = null
    private var savedQueue: QueuePersistence? = null
    private var media: MediaSession? = null
    private var shown = false

    /** The part of the start that happens before the window can draw anything. */
    private suspend fun open() {
        useLanguage(settings.get(AppLanguageKey))
        needsSetup = settings.get(OnboardingCompletedKey) != true
        if (needsSetup) Log.i(TAG, "First run: showing setup")
        // The proxy and DNS settings come first: nothing may connect before they apply.
        koin.get<NetworkWatcher>()
        koin.get<SearchController>()
        val player = koin.get<PlayerController>()
        media = MediaSession(player)
        koin.get<Notices>()
        koin.get<SponsorBlockSkipper>() // watches the player from now on
        koin.get<SleepTimer>()
        koin.get<Library>()
        val youTube = koin.get<YouTubeSession>()
        koin.get<HomeController>() // fetches only once the Home page is watched
        koin.get<NewsController>()
        koin.get<LyricsController>()
        koin.get<ScrobbleServices>()
        koin.get<PlaylistCopyController>()
        koin.get<UpdateChecker>()
        // Connect to YouTube Music in the background so the first search is quick.
        if (hooks.online) {
            scope.launch(Dispatchers.IO) {
                runCatching { youTube.prepare() }
                    .onFailure { Log.w("youtube", "Could not prepare the YouTube session", it) }
            }
        }
        history = koin.get<HistoryRecorder>() // records what is played from now on
        savedQueue = koin.get<QueuePersistence>() // brings the last queue back, paused
        koin.get<BlockedArtistEvictor>() // keeps blocked artists out of the queue
        koin.get<DislikeSkipper>() // passes over disliked songs
        koin.get<EndlessQueue>() // adds similar songs when the queue is nearly over
        if (hooks.online) koin.get<LyricsPreloader>() // fetches the next songs' lyrics once music plays
        awaitSavedQueue(player)
    }

    /** "ready" carries the saved queue, so it waits until the player has it. */
    private suspend fun awaitSavedQueue(player: PlayerController) {
        if (!File(paths.root, QUEUE_FILE).isFile || settings.get(PersistentQueueKey) == false) return
        withTimeoutOrNull(RESTORE_WAIT_MS) {
            val allowed = restoring.await()
            if (allowed.currentIndex >= 0) player.queue.state.first { it.current != null }
        } ?: Log.w(TAG, "The saved queue was not back in time")
    }

    /** What `Main.kt` does once the window has shown its first frame. A second call does nothing. */
    suspend fun shown() {
        if (shown) return
        shown = true
        val scrobbling = koin.get<ScrobbleServices>()
        withContext(Dispatchers.IO) { scrobbling.load() }
        koin.get<Scrobbler>() // tells Last.fm and ListenBrainz what is played, if switched on
        if (hooks.online) koin.get<UpdateChecker>().checkOnStart()
        koin.get<SyncController>()
        koin.get<Downloads>() // the download buttons, marks and lists
        koin.get<SignInController>()
        scope.launch(Dispatchers.IO) { runCatching { koin.get<BrowserRuntime>().removeLeftovers() } }
        scope.launch(Dispatchers.IO) {
            // Puts downloaded files and the library back in step after a crash.
            runCatching { koin.get<DownloadStore>().tidyUp() }
                .onFailure { Log.w("download", "Could not tidy the downloads: ${it.javaClass.simpleName}") }
            if (hooks.online) {
                // Then carries on with the songs still waiting from the last run.
                koin.get<DownloadEngine>().start().join()
                // Covers and lyrics the last run did not get to.
                koin.get<DownloadExtras>().catchUp(koin.get<DownloadStore>().queued())
            }
        }
        // Media keys and the Windows volume overlay; connecting takes a moment. Without a window
        // there are none: the fallback would take the media keys away from the app in use.
        if (options.window != 0L) {
            scope.launch(Dispatchers.IO) {
                val session = media ?: return@launch
                val controls = systemMediaControls(Pointer(options.window), session::onButton) ?: return@launch
                session.attach(CoveredControls(controls, CoverServer { url -> koin.get<Covers>().cover(url, MEDIA_COVER_PX) }))
            }
        }
    }

    /** As the end of `main()`: the queue and the history first, while player and database still work. */
    suspend fun close() {
        val work = scope.coroutineContext.job
        work.cancel()
        runCatching { savedQueue?.close() } // saves the place in the song while the player still knows it
            .onFailure { Log.e(TAG, "Could not save the queue", it) }
        runCatching { history?.close() } // saves the play that is going on
            .onFailure { Log.e(TAG, "Could not save the history", it) }
        // Only now, and not for long: the window ends the program 3 s after "stop", and a task
        // that will not end must not cost the queue or the history.
        withTimeoutOrNull(1_000) { work.join() }
        runCatching { media?.close() }
        runCatching { koinApp.close() }.onFailure { Log.e(TAG, "Could not close everything", it) }
        runCatching { settings.edit { } } // waits for the saves the window asked for just before
        runCatching { settings.close() }
        useLanguage(SYSTEM_DEFAULT)
    }

    companion object {
        const val QUEUE_FILE = "queue.json"

        suspend fun start(
            options: StartOptions,
            paths: AppPaths,
            hooks: Hooks,
            windows: BrowserWindows,
        ): App {
            val restoring = CompletableDeferred<SavedQueue>()
            val koinApp = koinApplication { modules(brainModules(paths, options, hooks, restoring, windows)) }
            val handler =
                CoroutineExceptionHandler { _, error -> Log.e(TAG, "A background task failed", error) }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + handler)
            val app = App(options, hooks, koinApp, scope, restoring)
            // The first colours take some tenths of a second (Windows' setting, the colour
            // library): worked out beside the rest, so that "ready" finds them made.
            scope.launch { app.theme.first() }
            try {
                app.open()
            } catch (error: Throwable) {
                app.close()
                throw error
            }
            return app
        }
    }
}

/** The modules of `AppModule.kt`, without the picture loader and what only the window needs. */
private fun brainModules(
    paths: AppPaths,
    options: StartOptions,
    hooks: Hooks,
    restoring: CompletableDeferred<SavedQueue>,
    windows: BrowserWindows,
): List<Module> =
    listOf(
        platformModule(paths),
        youTubeModule(windows),
        searchModule(hooks),
        playerModule(options, hooks, restoring),
        streamModule(),
        sponsorBlockModule(),
        lyricsModule(),
        scrobbleModule(),
        updateModule(options.version),
        libraryModule(),
        onlineModule(hooks),
    ) + listOfNotNull(hooks.overrides)

private fun platformModule(paths: AppPaths) =
    module {
        single { paths }
        single { SettingsStore(get<AppPaths>().settingsFile) }
        // %APPDATA%\YumaDesktop\db\song.db; created on first use, so it costs nothing at start.
        single { MusicDatabase.open(get<AppPaths>().db) } withOptions { onClose { it?.close() } }
        single { AppNetwork() }
        single { StreamRelay(get<AppNetwork>().calls) } withOptions { onClose { it?.close() } }
        single {
            val resolver = get<StreamResolver>()
            val player = get<PlayerController>()
            NetworkWatcher(get(), get()) { reconnect(resolver, player) }
        } withOptions { onClose { it?.close() } }
        single { Notices() }
    }

private fun youTubeModule(windows: BrowserWindows) =
    module {
        // Windows' language, not the app language chosen in Settings, decides "system default".
        single { YouTubeSession(get(), AppLanguages.system, AccountStore(get<AppPaths>().accounts)) }
        single {
            val network = get<AppNetwork>()
            val paths = get<AppPaths>()
            BrowserRuntime(paths.kcef, paths.kcefProfile, { network.client }, windows, proxy = { network.config.proxy })
        } withOptions { onClose { it?.close() } }
        single { SyncRecordStore(File(get<AppPaths>().db, SyncRecordStore.FILE_NAME)) }
        single { RecentLikes() }
        single {
            SyncController(get(), YtmSync(get(), YouTubeMusicApi, get(), get()), get())
        } withOptions { onClose { it?.close() } }
        single { YtmWriteBack(get(), get(), YouTubeMusicApi, get(), get(), get()) } withOptions { onClose { it?.close() } }
        // Spotify: spotifycore's log and query-id refresher are set up here, once.
        single {
            SpotifyCoreWeb.install(get<AppPaths>().cache)
            SpotifySession(SpotifyAccountStore(get<AppPaths>().accounts))
        }
        single {
            val sync = get<SyncController>()
            SignInController(get(), get(), onAccountChanged = sync::accountChanged, spotify = get())
        } withOptions { onClose { it?.close() } }
    }

private fun searchModule(hooks: Hooks) =
    module {
        single<SearchSource> { hooks.searchSource ?: YouTubeSearchSource(get()) }
        single { SearchHistory(get()) }
        single { SearchController(get(), get()) }
    }

/**
 * The engine is created on the first song (loading libmpv takes a moment, so the controller
 * does it off the UI thread); both are closed when Koin stops.
 */
private fun playerModule(
    options: StartOptions,
    hooks: Hooks,
    restoring: CompletableDeferred<SavedQueue>,
) =
    module {
        single<PlayerEngine> {
            // "null": libmpv plays without sound (checks).
            hooks.engine?.invoke() ?: CalmEngine(MpvPlayerEngine.create(if (options.silent) "null" else "wasapi"))
        } withOptions { onClose { it?.close() } }
        single {
            val koin = this
            PlayerController(
                // A downloaded song plays from its file; everything else is streamed.
                streams = hooks.streams ?: OfflineStreamSource(get(), SettingsStreamSource(get(), get(), get(), get())),
                engineFactory = { koin.get<PlayerEngine>() },
                settings = get(),
                notices = get(),
            )
        } withOptions { onClose { it?.close() } }
        single { SleepTimer(get()) } withOptions { onClose { it?.close() } }
        single {
            val library = get<Library>()
            QueuePersistence(
                player = get(),
                file = File(get<AppPaths>().root, App.QUEUE_FILE),
                settings = get(),
                filter = { saved ->
                    val filter = library.currentFilter()
                    saved.filtered { filter.allows(it) }.also { restoring.complete(it) }
                },
            )
        } withOptions { onClose { it?.close() } }
        single {
            BlockedArtistEvictor(get(), get<Library>().contentFilter.filterNotNull())
        } withOptions { onClose { it?.close() } }
        single { DislikeSkipper(get(), get<Library>().dislikes.ids) } withOptions { onClose { it?.close() } }
        single {
            val api = get<OnlineApi>()
            val youTube = get<YouTubeSession>()
            val library = get<Library>()
            EndlessQueue(
                player = get(),
                similar = { songId ->
                    if (hooks.onlineApi == null) youTube.prepare()
                    val found = api.queue(WatchEndpoint(videoId = songId))
                    library.currentFilter().apply(found).map { it.toTrack() }
                },
                enabled = get<SettingsStore>().observe(AutoLoadMoreKey, true),
                busy = get<QueueFiller>().filling,
            )
        } withOptions { onClose { it?.close() } }
    }

/** What is saved: likes, history and playlists. The database opens on first use. */
private fun libraryModule() =
    module {
        single { Library(get(), get(), get(), writeBack = get()) } withOptions { onClose { it?.close() } }
        single { DownloadStore(get<AppPaths>().downloads, get()) }
        single { SavedCovers(File(get<AppPaths>().downloads, "covers"), get<AppNetwork>().calls) }
        single {
            val settings = get<SettingsStore>()
            Covers(File(get<AppPaths>().cache, "covers2"), get(), get<AppNetwork>().calls) { pictureLimit(settings.get(MaxImageCacheSizeKey)) }
        } withOptions { onClose { it?.close() } }
        single {
            val lyrics = get<LyricsController>()
            DownloadExtras(get(), get(), lyrics::preload)
        } withOptions { onClose { it?.close() } }
        single {
            val extras = get<DownloadExtras>()
            DownloadEngine(
                get(),
                ResolverDownloadStreams(get(), get()),
                get<AppNetwork>().calls,
                onDownloaded = { extras.fetch(it) },
            )
        } withOptions { onClose { it?.close() } }
        single {
            Downloads(get(), get(), get(), covers = get()).also { it.followLikes(get<Library>().likes, get()) }
        } withOptions { onClose { it?.close() } }
        single {
            HistoryRecorder(
                states = get<PlayerController>().state,
                store = DatabaseHistoryStore(get()),
                settings = get<SettingsStore>().historySettings,
            )
        } withOptions { onClose { it?.close() } }
    }

/** The pages read from YouTube Music. Nothing is fetched until a page is opened. */
private fun onlineModule(hooks: Hooks) =
    module {
        single<OnlineApi> { hooks.onlineApi ?: YouTubeOnlineApi(get()) }
        single {
            val youTube = get<YouTubeSession>()
            val settings = get<SettingsStore>()
            OnlinePages().apply {
                clearOn(youTube.accountState)
                clearOn(settings.contentChoices) // pages are in one language and country
            }
        } withOptions { onClose { it?.close() } }
        single { QueueFiller(get()) } withOptions { onClose { it?.close() } }
        single {
            val youTube = get<YouTubeSession>()
            SpotifyMatcher(get()) { query ->
                hooks.spotifySearch?.let { return@SpotifyMatcher it(query) }
                youTube.prepare()
                YouTube
                    .search(query, SearchFilter.FILTER_SONG)
                    .getOrThrow()
                    .items
                    .filterIsInstance<SongItem>()
            }
        }
        // Copying a Spotify playlist. Nothing is read until someone asks for a copy.
        single {
            val spotify = get<SpotifySession>()
            val youTube = get<YouTubeSession>()
            val matcher =
                SongOrVideoMatcher(get(), get()) { query ->
                    if (hooks.spotifySearch != null) return@SongOrVideoMatcher emptyList() // tests stay offline
                    youTube.prepare()
                    YouTube
                        .search(query, SearchFilter.FILTER_VIDEO)
                        .getOrThrow()
                        .items
                        .filterIsInstance<SongItem>()
                }
            PlaylistCopyController(
                PlaylistCopier(
                    reader = { id -> spotify.playlistTracks(id).getOrThrow() },
                    resolve = matcher::match,
                    writer = PlaylistCopyWriter(get(), InnerTubePlaylists(get())),
                ),
            )
        } withOptions { onClose { it?.close() } }
        // The announcements; nothing is asked until the sidebar or the page wants them.
        single<NewsApi> { hooks.newsApi ?: GitHubNewsApi(get<AppNetwork>().calls) }
        single<SpotifyReader> {
            val spotify = get<SpotifySession>()
            hooks.spotifySongs ?: SpotifyReader { id -> spotify.playlistTracks(id).getOrThrow() }
        }
        single { NewsController(get(), get()) } withOptions { onClose { it?.close() } }
        single {
            val youTube = get<YouTubeSession>()
            val settings = get<SettingsStore>()
            HomeController(get(), get(), reloadOn = combine(youTube.accountState, settings.contentChoices, ::Pair))
        } withOptions { onClose { it?.close() } }
    }

/** Lyrics. Nothing connects until lyrics are asked for. */
private fun lyricsModule() =
    module {
        single { LyricsHttp(get()) } withOptions { onClose { it?.close() } }
        single { LyricsTranslator(get<AppNetwork>().calls, get<AppPaths>().cache) }
        single {
            val http = get<LyricsHttp>()
            LyricsHelper(get(), beforeAsking = http::prepare)
        }
        single { LyricsController(get<MusicDatabase>(), get<LyricsHelper>(), get<SettingsStore>(), get<LyricsTranslator>()) } withOptions { onClose { it?.close() } }
        single { LyricsPreloader(get<PlayerController>(), get(), get()) } withOptions { onClose { it?.close() } }
    }

/** The update check. Nothing is asked until the window has shown. */
private fun updateModule(version: String) =
    module {
        single { UpdateChecker(GitHubUpdateApi(get<AppNetwork>().calls), get(), version) } withOptions { onClose { it?.close() } }
    }

/** Last.fm and ListenBrainz. Nothing connects until the user signs in and plays music. */
private fun scrobbleModule() =
    module {
        single { ScrobbleServices(ScrobbleAccountStore(get<AppPaths>().accounts), ListenBrainzClient(get<AppNetwork>().calls)) }
        single {
            val services = get<ScrobbleServices>()
            Scrobbler(
                states = get<PlayerController>().state,
                settings = get<SettingsStore>().scrobbleSettings,
                targets = listOf(LastFmTarget(services), ListenBrainzTarget(services)),
            )
        } withOptions { onClose { it?.close() } }
    }

private fun sponsorBlockModule() =
    module {
        single { SponsorBlockRepository(get<AppNetwork>().calls) }
        single {
            val repository = get<SponsorBlockRepository>()
            SponsorBlockSkipper(
                player = get(),
                lookup = repository::segmentsToSkip,
                settings = get<SettingsStore>().sponsorBlockSettings(),
                notices = get(),
            )
        } withOptions { onClose { it?.close() } }
    }

private fun streamModule() =
    module {
        // PoTokens: the BotGuard page opens only when a client that needs a token is about to be
        // asked, and closes after 5 quiet minutes.
        single {
            val network = get<AppNetwork>()
            val keys = PoTokenKeys(File(get<AppPaths>().cache, "potoken-keys.json")) { network.client }
            PoTokenGenerator(BrowserBotGuardFactory(get(), keys) { network.client })
        } withOptions { onClose { it?.close() } }
        single {
            val network = get<AppNetwork>()
            val settings = get<SettingsStore>()
            StreamResolver(
                get(),
                get<AppPaths>().cache,
                probe = OkHttpStreamProbe { network.client },
                poTokens = GeneratorPoTokenSource(get()) { settings.poTokenSettings() },
            )
        }
    }

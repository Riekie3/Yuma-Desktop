/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.yumadesktop.account.BrowserRuntime
import app.yumadesktop.account.SignInController
import app.yumadesktop.di.appModules
import app.yumadesktop.download.DownloadEngine
import app.yumadesktop.download.DownloadExtras
import app.yumadesktop.download.DownloadStore
import app.yumadesktop.download.Downloads
import app.yumadesktop.download.SavedCovers
import app.yumadesktop.history.HistoryRecorder
import app.yumadesktop.library.AutoPlaylistKind
import app.yumadesktop.library.Library
import app.yumadesktop.library.SpeedDialItem
import app.yumadesktop.lyrics.LocalLyrics
import app.yumadesktop.lyrics.LyricsController
import app.yumadesktop.lyrics.LyricsPreloader
import app.yumadesktop.media.MediaSession
import app.yumadesktop.media.systemMediaControls
import app.yumadesktop.network.NetworkWatcher
import app.yumadesktop.news.NewsController
import app.yumadesktop.notice.Notices
import app.yumadesktop.online.HomeController
import app.yumadesktop.platform.AppPaths
import app.yumadesktop.platform.Log
import app.yumadesktop.platform.QuickStart
import app.yumadesktop.platform.RotatingFileLog
import app.yumadesktop.platform.WindowsWindowFrame
import app.yumadesktop.platform.uses24HourClock
import app.yumadesktop.player.BlockedArtistEvictor
import app.yumadesktop.player.DislikeSkipper
import app.yumadesktop.player.EndlessQueue
import app.yumadesktop.player.MpvLibrary
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.QueuePersistence
import app.yumadesktop.player.SleepTimer
import app.yumadesktop.player.Track
import app.yumadesktop.player.toTrack
import app.yumadesktop.playlistcopy.PlaylistCopyController
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.yuma_app_icon
import app.yumadesktop.scrobble.ScrobbleServices
import app.yumadesktop.scrobble.Scrobbler
import app.yumadesktop.search.SearchController
import app.yumadesktop.search.SearchScreen
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.OnboardingCompletedKey
import app.yumadesktop.settings.QuickPicksDisplayMode
import app.yumadesktop.settings.QuickPicksDisplayModeKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.sponsorblock.SponsorBlockSkipper
import app.yumadesktop.sync.SyncController
import app.yumadesktop.ui.history.HistoryScreen
import app.yumadesktop.ui.home.HomeScreen
import app.yumadesktop.ui.items.LocalMenuHost
import app.yumadesktop.ui.items.LocalNotices
import app.yumadesktop.ui.items.LocalOnline
import app.yumadesktop.ui.items.MenuHost
import app.yumadesktop.ui.items.Online
import app.yumadesktop.ui.language.AppLanguages
import app.yumadesktop.ui.language.InAppLanguage
import app.yumadesktop.ui.library.AutoPlaylistScreen
import app.yumadesktop.ui.library.CollectionScreen
import app.yumadesktop.ui.library.LibraryDialogState
import app.yumadesktop.ui.library.LibraryDialogs
import app.yumadesktop.ui.library.LibraryScreen
import app.yumadesktop.ui.library.LocalDownloads
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.library.LocalLibraryDialogs
import app.yumadesktop.ui.library.PlaylistScreen
import app.yumadesktop.ui.news.LocalNews
import app.yumadesktop.ui.news.NewsArticleScreen
import app.yumadesktop.ui.news.NewsScreen
import app.yumadesktop.ui.online.OnlineScreens
import app.yumadesktop.ui.online.isOnline
import app.yumadesktop.ui.player.FullPlayer
import app.yumadesktop.ui.settings.AppStorage
import app.yumadesktop.ui.settings.SettingsPage
import app.yumadesktop.ui.settings.SettingsScreen
import app.yumadesktop.ui.settings.SignInWindow
import app.yumadesktop.ui.settings.appVersion
import app.yumadesktop.ui.setup.FirstRun
import app.yumadesktop.ui.setup.SetupScreen
import app.yumadesktop.ui.setup.finishSetup
import app.yumadesktop.ui.shell.AppShell
import app.yumadesktop.ui.shell.LocalShellState
import app.yumadesktop.ui.shell.LocalWindowFrame
import app.yumadesktop.ui.shell.LocalWindowSeen
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.PlaceholderScreen
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.shell.ShellState
import app.yumadesktop.ui.shell.WindowArea
import app.yumadesktop.ui.shell.WindowTitleStrip
import app.yumadesktop.ui.shell.handleEscape
import app.yumadesktop.ui.shell.handleShortcut
import app.yumadesktop.ui.shell.isDrawnByProcessor
import app.yumadesktop.ui.stats.LocalClock24
import app.yumadesktop.ui.stats.StatsScreen
import app.yumadesktop.ui.stats.YearInMusicScreen
import app.yumadesktop.ui.theme.DefaultThemeColor
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.ui.theme.YumaTheme
import app.yumadesktop.ui.theme.isDark
import app.yumadesktop.ui.theme.themeSettings
import app.yumadesktop.ui.theme.yumaColorScheme
import app.yumadesktop.ui.update.UpdateBanner
import app.yumadesktop.ui.yds.artworkThemeColor
import app.yumadesktop.update.UpdateChecker
import app.yumadesktop.youtube.YouTubeSession
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.sun.jna.Native
import java.io.File
import kotlin.system.exitProcess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import re.muwmix.yuma.innertube.SearchFilter
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.innertube.models.SongItem
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.skia.EncodedImageFormat
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin

const val APP_NAME = "Yuma Desktop"

/** `-Dyuma.smokeTest=<seconds>` closes the window automatically (used by checks). */
private val smokeTestSeconds: Long? = System.getProperty("yuma.smokeTest")?.toLongOrNull()

/**
 * `-Dyuma.smokeShot=<file.png>` renders the app content off-screen to a PNG.
 * Off-screen on purpose: a screen capture could include whatever else is on the user's screen.
 */
private val smokeShotPath: String? = System.getProperty("yuma.smokeShot")

/**
 * `-Dyuma.smokePlay=<search>` plays the first song found with the volume at 0, then minimises
 * the window (the media-key check of task 2.6). Use it with `-Dyuma.dataDir`, as the volume is saved.
 */
private val smokePlayQuery: String? = System.getProperty("yuma.smokePlay")

/** See [smokeData]. */
private val smokeDataSteps: String? = System.getProperty("yuma.smokeData")

/** See [perfRun]. */
private val perfRunQuery: String? = System.getProperty("yuma.perfRun")

/** See [perfScroll] (task 5.16 check); closes the app when done. */
private val perfScrollFolder: String? = System.getProperty("yuma.perfScroll")

/** See [perfDownloads] (task 9.9 check); closes the app when done. */
private val perfDownloadsStage: String? = System.getProperty("yuma.perfDownloads")

/**
 * `-Dyuma.smokeSignIn=<seconds>` opens Settings and the sign-in window (downloading the
 * browser first if needed, without asking), keeps it open that long off-screen, then closes the
 * app. The log shows which pages loaded (hosts only). Nobody signs in (task 4.1 check).
 */
private val smokeSignInSeconds: Long? = System.getProperty("yuma.smokeSignIn")?.toLongOrNull()

/** `-Dyuma.quickStartDelay=<seconds>`: when the quick-start file is built after the window shows (task 8.2). */
private val quickStartDelaySeconds: Long = System.getProperty("yuma.quickStartDelay")?.toLongOrNull() ?: 30

/**
 * Starts Java's window system and loads the drawing library on a second thread, while the main
 * thread reads the settings and builds the app's services: about 0.3 s of the start happens
 * at the same time instead of one after the other (task 8.2).
 */
private fun warmUpGraphics() {
    Thread({
        runCatching {
            java.awt.Toolkit.getDefaultToolkit()
            java.awt.GraphicsEnvironment
                .getLocalGraphicsEnvironment()
                .defaultScreenDevice.defaultConfiguration
            org.jetbrains.skiko.Library.load()
        }
    }, "graphics-warm-up").apply {
        isDaemon = true
        start()
    }
}

/** See [smokePoToken] (task 4.2 check); closes the app when done. */
private val smokePoTokenQuery: String? = System.getProperty("yuma.smokePoToken")

@Composable
fun AppContent(
    theme: ThemeSettings = ThemeSettings(),
    navigator: Navigator = remember { Navigator() },
    search: SearchController? = null,
    player: PlayerController? = null,
    shell: ShellState = remember { ShellState() },
    settings: SettingsStore? = null,
    notices: Notices? = null,
    sleepTimer: SleepTimer? = null,
    library: Library? = null,
    youTube: YouTubeSession? = null,
    signIn: SignInController? = null,
    sync: SyncController? = null,
    home: HomeController? = null,
    online: Online? = null,
    news: NewsController? = null,
    storage: AppStorage? = null,
    lyrics: LyricsController? = null,
    scrobbling: ScrobbleServices? = null,
    playlistCopy: PlaylistCopyController? = null,
    updates: UpdateChecker? = null,
    downloads: Downloads? = null,
) {
    // Outside the language switch, so that an open dialog's state outlives it.
    val dialogs = remember { LibraryDialogState() }
    val menuWork = rememberCoroutineScope()
    val menus =
        remember(player, notices, navigator, shell) {
            MenuHost(player, notices, menuWork) {
                // A page opened from a menu in the full player must be seen.
                shell.closePlayer()
                navigator.navigate(it)
            }
        }
    InAppLanguage(theme.language) {
        val seed = themeSeed(theme, player)
        YumaTheme(theme, seed = seed) {
            CompositionLocalProvider(
                LocalLibrary provides library,
                LocalDownloads provides downloads,
                LocalLyrics provides lyrics,
                LocalLibraryDialogs provides dialogs,
                LocalShellState provides shell,
                LocalOnline provides online,
                LocalNews provides news,
                LocalNotices provides notices,
                LocalMenuHost provides menus,
            ) {
                LibraryDialogs(dialogs)
                AppShell(
                    navigator,
                    pinned = pinnedPlaylists(library),
                    player = player,
                    shell = shell,
                    notices = notices,
                    sleepTimer = sleepTimer,
                    fullPlayer =
                        player?.let { controller ->
                            {
                                // Always dark: it lies over the darkened cover.
                                YumaTheme(theme.copy(darkMode = DarkMode.ON, pureBlack = false), seed = seed) {
                                    FullPlayer(controller, shell, sleepTimer, navigator::navigate)
                                }
                            }
                        },
                ) { screen ->
                  Column {
                    if (updates != null) UpdateBanner(updates)
                    Box(Modifier.weight(1f)) {
                    when {
                        screen == Screen.Home && library != null ->
                            Playing(player) { id, play ->
                                val chosen by remember(settings) {
                                    settings?.observe(QuickPicksDisplayModeKey, QuickPicksDisplayMode.HERO.name)
                                        ?: flowOf(QuickPicksDisplayMode.HERO.name)
                                }.collectAsState(QuickPicksDisplayMode.HERO.name)
                                val mode = QuickPicksDisplayMode.entries.firstOrNull { it.name == chosen } ?: QuickPicksDisplayMode.HERO
                                HomeScreen(id, play, navigator::navigate, home, mode)
                            }
                        screen == Screen.Search && search != null ->
                            Playing(player) { id, play -> SearchScreen(search, id, play, navigator::navigate) }
                        screen == Screen.History && library != null ->
                            Playing(player) { id, play -> HistoryScreen(id, play) }
                        screen == Screen.Library && library != null ->
                            Playing(player) { id, play -> LibraryScreen(id, play, navigator::navigate, sync, youTube) }
                        screen is Screen.AutoPlaylist && library != null ->
                            Playing(player) { id, play -> AutoPlaylistScreen(screen.kind, id, play) }
                        screen is Screen.LibraryAlbum && library != null ->
                            Playing(player) { id, play ->
                                val songs = remember(screen.id) { library.browse.albumSongs(screen.id) }
                                CollectionScreen(songs, id, play)
                            }
                        screen is Screen.LibraryArtist && library != null ->
                            Playing(player) { id, play ->
                                val songs = remember(screen.id) { library.browse.artistSongs(screen.id) }
                                CollectionScreen(songs, id, play)
                            }
                        screen is Screen.Playlist && library != null ->
                            Playing(player) { id, play ->
                                PlaylistScreen(screen.id, id, play, onDeleted = { navigator.back() })
                            }
                        screen == Screen.Stats && library != null ->
                            Playing(player) { id, play -> StatsScreen(id, play, navigator::navigate) }
                        screen == Screen.YearInMusic && library != null ->
                            Playing(player) { _, play -> YearInMusicScreen(play) }
                        screen == Screen.News && news != null ->
                            NewsScreen { navigator.navigate(Screen.NewsArticle(it.id, it.title)) }
                        screen is Screen.NewsArticle && news != null -> NewsArticleScreen(screen.id)
                        screen == Screen.Settings && settings != null ->
                            SettingsScreen(settings, youTube, signIn, sync, storage, scrobbling, playlistCopy, updates)
                        online != null && screen.isOnline ->
                            Playing(player) { id, play -> OnlineScreens(screen, id, play, navigator::navigate) }
                        else -> PlaceholderScreen(screen)
                    }
                    }
                  }
                }
            }
        }
    }
}

/** The theme colour: from the cover of the song playing, when that setting is on. */
@Composable
private fun themeSeed(
    theme: ThemeSettings,
    player: PlayerController?,
): Color {
    if (player == null || !theme.dynamicTheme) return DefaultThemeColor
    val cover by
        remember(player) { player.queue.state.map { it.current?.track?.thumbnailUrl }.distinctUntilChanged() }
            .collectAsState(null)
    val dark = theme.isDark()
    return artworkThemeColor(cover) { seed ->
        // Worked out now, off the UI thread: for the window, and for the always dark full player.
        yumaColorScheme(dark, theme.pureBlack, seed)
        yumaColorScheme(dark = true, pureBlack = false, seed = seed)
    }
}

/** The playlists pinned to speed dial, which the sidebar lists too. */
@Composable
private fun pinnedPlaylists(library: Library?): List<Screen.Playlist> {
    if (library == null) return emptyList()
    val playlists by
        remember(library) {
            library.speedDial.items.map { items ->
                items.filterIsInstance<SpeedDialItem.OfPlaylist>().map {
                    Screen.Playlist(it.playlist.id, it.playlist.playlist.name)
                }
            }
        }.collectAsState(emptyList())
    return playlists
}

/** Gives a list page the song in the player (to highlight it) and a way to play from the list. */
@Composable
private fun Playing(
    player: PlayerController?,
    page: @Composable (playingId: String?, play: ((List<Track>, Int) -> Unit)?) -> Unit,
) {
    if (player == null) {
        page(null, null)
        return
    }
    // Only the song's id, so the list is not redrawn by every other queue change.
    val playingId by
        remember(player) { player.queue.state.map { it.current?.track?.id }.distinctUntilChanged() }.collectAsState(null)
    val play = remember(player) { { tracks: List<Track>, index: Int -> player.play(tracks, index) } }
    page(playingId, play)
}

/** Renders [content] off-screen at [width]x[height] px and saves it as a PNG. */
fun renderToPng(
    path: String,
    width: Int = 1200,
    height: Int = 780,
    content: @Composable () -> Unit,
) {
    ImageComposeScene(width, height, content = content).use { scene ->
        scene.render() // first frame
        scene.savePng(path, timeNanos = 100_000_000L) // after 100 ms of animations
    }
}

/**
 * The same inside the running app, for a page that first has to read its data and pictures
 * ([settleMillis]). Call it on the UI thread: Compose allows no other thread to draw while
 * a window is open. The waiting does not block it.
 */
private suspend fun renderInApp(
    path: String,
    settleMillis: Long,
    content: @Composable () -> Unit,
) {
    // Effects run when the UI thread is next free, as in a window. The scene's own default runs
    // them at once, even in the middle of a layout, which some pages cannot take.
    ImageComposeScene(1200, 780, coroutineContext = Dispatchers.Main, content = content).use { scene ->
        scene.render()
        var time = 0L
        repeat((settleMillis / 50).toInt()) {
            delay(50)
            time += 50_000_000L
            scene.render(time)
        }
        scene.savePng(path, time + 100_000_000L)
    }
}

private fun ImageComposeScene.savePng(
    path: String,
    timeNanos: Long,
) {
    val data = render(timeNanos).encodeToData(EncodedImageFormat.PNG) ?: error("PNG encoding failed")
    File(path).writeBytes(data.bytes)
}

/** The page a smoke step names. */
private fun screenNamed(name: String): Screen? =
    when (name) {
        "home" -> Screen.Home
        "search" -> Screen.Search
        "library" -> Screen.Library
        "history" -> Screen.History
        "settings", "about" -> Screen.Settings
        "explore" -> Screen.Explore
        "newreleases" -> Screen.NewReleases
        "charts" -> Screen.Charts
        "news" -> Screen.News
        "stats" -> Screen.Stats
        "year" -> Screen.YearInMusic
        "downloads" -> Screen.AutoPlaylist(AutoPlaylistKind.DOWNLOADED)
        else -> null
    }

fun main() {
    val startNanos = System.nanoTime()
    warmUpGraphics()
    AppLanguages.system // remember Windows' language before anything changes Java's default
    val paths = AppPaths.resolve().also { it.createDirectories() }
    Log.install(RotatingFileLog(paths.logs))
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        Log.e("crash", "Uncaught error on thread ${thread.name}", error)
        Log.flush()
    }
    Log.i(
        "app",
        "$APP_NAME starting (Java ${System.getProperty("java.version")}, start-up archive " +
            "${if (QuickStart.javaUsesArchive()) "used" else "not used"}), data folder ${paths.root}",
    )
    val playerDll = MpvLibrary.folder()?.resolve(MpvLibrary.DLL_NAME)
    Log.i("app", "Player library: ${playerDll ?: "system search path"} (found: ${playerDll?.isFile})")
    val koin = startKoin { modules(appModules(paths)) }.koin
    val settings = koin.get<SettingsStore>()
    // Read before the window opens (a tiny file), so the first frame already has the right theme.
    val initialTheme = runBlocking { settings.themeSettings.first() }
    // First-run setup (task 5.13). The check runs that play or measure go straight to the app.
    val unattended =
        smokePlayQuery != null || smokeSignInSeconds != null || smokePoTokenQuery != null || perfRunQuery != null ||
            perfScrollFolder != null || perfDownloadsStage != null
    val needsSetup = !unattended && runBlocking { settings.get(OnboardingCompletedKey) != true }
    if (needsSetup) Log.i("app", "First run: showing setup")
    // The proxy and DNS settings come first: nothing may connect before they apply.
    koin.get<NetworkWatcher>()
    SingletonImageLoader.setSafe { koin.get<ImageLoader>() }
    val search = koin.get<SearchController>()
    val player = koin.get<PlayerController>()
    val media = MediaSession(player)
    val notices = koin.get<Notices>()
    koin.get<SponsorBlockSkipper>() // watches the player from now on
    val sleepTimer = koin.get<SleepTimer>()
    val library = koin.get<Library>()
    // Started once the window shows (below): they open the database, which would delay it.
    var history: HistoryRecorder? = null
    var savedQueue: QueuePersistence? = null
    // Created with them, after the window: shown in Settings, the browser loads only on sign-in.
    var signIn by mutableStateOf<SignInController?>(null)
    var sync by mutableStateOf<SyncController?>(null)
    var downloads by mutableStateOf<Downloads?>(null)
    val youTube = koin.get<YouTubeSession>()
    val home = koin.get<HomeController>() // fetches only once the Home page shows
    val online = koin.get<Online>()
    val news = koin.get<NewsController>() // asks once the sidebar shows
    val storage = koin.get<AppStorage>()
    val lyrics = koin.get<LyricsController>() // asks only while lyrics are shown
    val scrobbling = koin.get<ScrobbleServices>() // reads its saved accounts once the window shows
    val playlistCopy = koin.get<PlaylistCopyController>() // copies only when asked
    val updates = koin.get<UpdateChecker>() // asks GitHub once the window shows, at most once a day
    // Connect to YouTube Music in the background so the first search is quick.
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        runCatching { youTube.prepare() }
            .onFailure { Log.w("youtube", "Could not prepare the YouTube session", it) }
    }

    application(exitProcessOnExit = false) {
        val state = rememberWindowState(size = DpSize(1200.dp, 780.dp))
        val navigator = remember { Navigator() }
        val shell = remember { ShellState() }
        Window(
            onCloseRequest = ::exitApplication,
            title = APP_NAME,
            icon = painterResource(Res.drawable.yuma_app_icon),
            state = state,
            onPreviewKeyEvent = { handleShortcut(it, navigator, search::requestFocus, shell::toggleQueue, player, shell) },
            onKeyEvent = { handleEscape(it, shell) },
        ) {
            window.minimumSize = java.awt.Dimension(900, 600)
            val savedTheme by remember { settings.themeSettings }.collectAsState(initialTheme)
            // Without a graphics chip the glass and blur cost several times as much: they are left out.
            var byProcessor by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                fun look() {
                    byProcessor = isDrawnByProcessor(window.renderApi)
                    if (byProcessor) Log.i("window", "Drawn by the processor: flat look")
                }
                window.onRenderApiChanged(::look)
                withFrameNanos {} // the way of drawing is settled with the first frame
                look()
            }
            val theme = if (byProcessor) savedTheme.copy(disableBlur = true) else savedTheme
            // No Windows title bar: the app draws the window buttons itself. If Windows will not
            // give the bar up, it stays and the app's buttons do not show.
            var frame by remember { mutableStateOf<WindowsWindowFrame?>(null) }
            DisposableEffect(Unit) { onDispose { frame?.remove() } }
            LaunchedEffect(Unit) {
                withFrameNanos {} // the window exists by now
                frame = runCatching { Native.getWindowPointer(window) }.getOrNull()?.let(WindowsWindowFrame::install)
                if (frame != null) {
                    // Java measured the window with a title bar: a change of size makes it look again.
                    window.setSize(window.width, window.height + 1)
                    window.setSize(window.width, window.height - 1)
                    delay(200)
                    Log.i("window", "Own title bar: insets ${window.insets}, content ${window.contentPane.width}x${window.contentPane.height}")
                }
            }
            val clock24 = remember { uses24HourClock() }
            CompositionLocalProvider(
                LocalWindowFrame provides frame,
                LocalWindowSeen provides !state.isMinimized,
                LocalClock24 provides clock24,
            ) {
            WindowArea {
            FirstRun(
                settings,
                needsSetup,
                setup = {
                    Box {
                        SetupScreen(theme, settings, youTube, signIn)
                        WindowTitleStrip()
                    }
                },
            ) {
                // Every one of them by name: MainWindowWiringTest checks that none is left out.
                AppContent(
                    theme = theme,
                    navigator = navigator,
                    search = search,
                    player = player,
                    shell = shell,
                    settings = settings,
                    notices = notices,
                    sleepTimer = sleepTimer,
                    library = library,
                    youTube = youTube,
                    signIn = signIn,
                    sync = sync,
                    home = home,
                    online = online,
                    news = news,
                    storage = storage,
                    lyrics = lyrics,
                    scrobbling = scrobbling,
                    playlistCopy = playlistCopy,
                    updates = updates,
                    downloads = downloads,
                )
            }
            }
            }
            signIn?.let { controller ->
                val browser by controller.browser.collectAsState()
                val service by controller.service.collectAsState()
                browser?.let {
                    SignInWindow(it, theme, onCloseRequest = controller::cancel, offScreen = smokeSignInSeconds != null, service = service)
                }
            }
            LaunchedEffect(Unit) {
                withFrameNanos {} // first frame drawn
                val ms = (System.nanoTime() - startNanos) / 1_000_000
                delay(300) // the window applies its size just after the first frame
                Log.i("app", "Window '${window.title}' ready after $ms ms, size ${window.width}x${window.height}, icon ${window.iconImages.firstOrNull()?.let { "${it.getWidth(null)}x${it.getHeight(null)}" } ?: "none"}")
                history = koin.get<HistoryRecorder>() // records what is played from now on
                savedQueue = koin.get<QueuePersistence>() // brings the last queue back, paused
                koin.get<BlockedArtistEvictor>() // keeps blocked artists out of the queue
                koin.get<DislikeSkipper>() // passes over disliked songs
                koin.get<EndlessQueue>() // adds similar songs when the queue is nearly over
                koin.get<LyricsPreloader>() // fetches the next songs' lyrics once music plays
                withContext(Dispatchers.IO) { scrobbling.load() }
                koin.get<Scrobbler>() // tells Last.fm and ListenBrainz what is played, if switched on
                updates.checkOnStart()
                // Once per version, a while after the first start: the quick-start file (task 8.2).
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    delay(quickStartDelaySeconds * 1000)
                    QuickStart.ofThisApp(appVersion)?.buildIfNeeded()
                }
                sync = koin.get<SyncController>()
                downloads = koin.get<Downloads>() // the download buttons, marks and lists
                signIn = koin.get<SignInController>()
                launch(Dispatchers.IO) { runCatching { koin.get<BrowserRuntime>().removeLeftovers() } }
                launch(Dispatchers.IO) {
                    // Puts downloaded files and the library back in step after a crash.
                    runCatching { koin.get<DownloadStore>().tidyUp() }
                        .onFailure { Log.w("download", "Could not tidy the downloads: ${it.javaClass.simpleName}") }
                    // Then carries on with the songs still waiting from the last run.
                    koin.get<DownloadEngine>().start().join()
                    // Covers and lyrics the last run did not get to.
                    koin.get<DownloadExtras>().catchUp(koin.get<DownloadStore>().queued())
                }
                // Media keys and the Windows volume overlay; connecting takes a moment, so not on the UI thread.
                val hwnd = runCatching { Native.getWindowPointer(window) }.getOrNull()
                withContext(Dispatchers.IO) { systemMediaControls(hwnd, media::onButton) }?.let(media::attach)
                smokePlayQuery?.let { query ->
                    player.setVolume(0f)
                    val songs =
                        withContext(Dispatchers.IO) {
                            koin.get<YouTubeSession>().prepare()
                            YouTube.search(query, SearchFilter.FILTER_SONG).getOrNull()?.items?.filterIsInstance<SongItem>()
                        }
                    if (songs.isNullOrEmpty()) {
                        Log.w("app", "Smoke play: nothing found for '$query'")
                    } else {
                        player.play(songs.map { it.toTrack() })
                        Log.i("app", "Smoke play: '${songs.first().title}', ${songs.size} songs queued, volume 0")
                        delay(1_500)
                        if (System.getProperty("yuma.smokeKeys") != null) {
                            smokeKeys(window, player, navigator, shell)
                        } else {
                            state.isMinimized = true
                            Log.i("app", "Smoke play: window minimised")
                            delay(8_000)
                            Log.i(
                                "app",
                                "Smoke play: ${player.state.value.status} at ${player.positionMs.value / 1000} s",
                            )
                        }
                    }
                }
                smokeDataSteps?.let { steps ->
                    smokeData(
                        steps,
                        player,
                        library,
                        search,
                        sync!!,
                        finishSetup = { finishSetup(settings) },
                        downloads = koin.get<Downloads>(),
                        lyrics = koin.get<LyricsController>(),
                    ) { page, path ->
                        val target =
                            if (page == "playlist") {
                                library.playlists.all().first().firstOrNull()?.let { Screen.Playlist(it.id, it.title) }
                            } else {
                                screenNamed(page)
                            }
                        val shown = Navigator().apply { target?.let(::navigate) }
                        renderInApp(path, settleMillis = 3_000) {
                            AppContent(
                                theme,
                                shown,
                                search,
                                player,
                                shell =
                                    ShellState().apply {
                                        if (page == "about") wantedSettingsPage = SettingsPage.ABOUT
                                        if (page == "lyrics") openPlayer()
                                    },
                                lyrics = koin.get<LyricsController>(),
                                settings = settings,
                                library = library,
                                downloads = koin.get<Downloads>(),
                                youTube = youTube,
                                signIn = signIn,
                                sync = sync,
                                home = home,
                                online = online,
                            )
                        }
                        Log.i("app", "Screenshot saved: $path")
                    }
                    exitApplication()
                }
                smokeShotPath?.let { path ->
                    delay(500)
                    val setupShowing = needsSetup && settings.get(OnboardingCompletedKey) != true
                    runCatching {
                        if (setupShowing) {
                            // Its text and picture take a moment to be read.
                            renderInApp(path, settleMillis = 2_000) { SetupScreen(theme, settings, youTube, signIn) }
                        } else {
                            renderToPng(path) { AppContent(theme) }
                        }
                    }
                        .onSuccess { Log.i("app", "Screenshot saved: $path") }
                        .onFailure { Log.e("app", "Screenshot failed", it) }
                }
                smokePoTokenQuery?.let { query ->
                    state.isMinimized = true
                    runCatching { smokePoToken(query, koin, player) }
                        .onFailure { Log.e("smoke", "Smoke PoToken failed", it) }
                    exitApplication()
                }
                smokeSignInSeconds?.let { seconds ->
                    smokeSignIn(signIn!!, seconds) { navigator.navigate(Screen.Settings) }
                    exitApplication()
                }
                perfScrollFolder?.let { folder ->
                    perfScroll(File(folder), window, navigator, home, library)
                    exitApplication()
                }
                perfDownloadsStage?.let { stage ->
                    val check =
                        DownloadCheck(
                            window, navigator, shell, player, library, youTube,
                            koin.get<DownloadEngine>(), koin.get<DownloadStore>(), koin.get<SavedCovers>(),
                        )
                    perfDownloads(stage, File(System.getProperty("yuma.perfOut") ?: paths.root.toString()), check)
                    exitApplication()
                }
                perfRunQuery?.let { query ->
                    perfRun(query, navigator, search, player) { state.isMinimized = it }
                    exitApplication()
                }
                smokeTestSeconds?.let {
                    delay(it * 1000)
                    exitApplication()
                }
            }
        }
    }

    savedQueue?.close() // first: saves the place in the song while the player still knows it
    history?.close() // saves the play that is going on, while the database is still open
    media.close()
    Log.i("app", "$APP_NAME closed")
    stopKoin()
    Log.close()
    exitProcess(0)
}

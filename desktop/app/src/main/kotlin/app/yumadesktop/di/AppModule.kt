/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.di

import app.yumadesktop.account.AccountStore
import app.yumadesktop.account.BrowserRuntime
import app.yumadesktop.account.SignInController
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
import app.yumadesktop.player.BlockedArtistEvictor
import app.yumadesktop.player.DislikeSkipper
import app.yumadesktop.player.EndlessQueue
import app.yumadesktop.player.MpvPlayerEngine
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.PlayerEngine
import app.yumadesktop.player.QueueFiller
import app.yumadesktop.player.QueuePersistence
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
import app.yumadesktop.settings.AutoLoadMoreKey
import app.yumadesktop.settings.MaxImageCacheSizeKey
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
import app.yumadesktop.sync.RecentLikes
import app.yumadesktop.sync.SyncController
import app.yumadesktop.sync.SyncRecordStore
import app.yumadesktop.sync.YouTubeMusicApi
import app.yumadesktop.sync.YtmSync
import app.yumadesktop.sync.YtmWriteBack
import app.yumadesktop.ui.images.createImageLoader
import app.yumadesktop.ui.images.imageCacheBytes
import app.yumadesktop.ui.items.Online
import app.yumadesktop.ui.language.AppLanguages
import app.yumadesktop.ui.settings.AppStorage
import app.yumadesktop.ui.settings.appVersion
import app.yumadesktop.update.GitHubUpdateApi
import app.yumadesktop.update.UpdateChecker
import app.yumadesktop.youtube.YouTubeSession
import app.yumadesktop.youtube.contentChoices
import coil3.ImageLoader
import java.io.File
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.runBlocking
import org.koin.core.module.Module
import org.koin.core.module.dsl.onClose
import org.koin.core.module.dsl.withOptions
import org.koin.dsl.module
import re.muwmix.yuma.innertube.SearchFilter
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.innertube.models.SongItem
import re.muwmix.yuma.innertube.models.WatchEndpoint

/** All Koin modules of the app. Later tasks add their own modules here. */
fun appModules(paths: AppPaths): List<Module> =
    listOf(
        platformModule(paths),
        youTubeModule(),
        searchModule(),
        playerModule(),
        streamModule(),
        sponsorBlockModule(),
        lyricsModule(),
        scrobbleModule(),
        updateModule(),
        libraryModule(),
        onlineModule(),
    )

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
            NetworkWatcher(get(), get()) {
                resolver.clear() // stream addresses only work for the connection that asked
                player.reload()
            }
        } withOptions { onClose { it?.close() } }
        single {
            val settings = get<SettingsStore>()
            createImageLoader(
                get<AppPaths>().cache,
                get<AppNetwork>().calls,
                diskBytes = {
                    // Coil asks off the UI thread, and the settings file is in memory by then.
                    imageCacheBytes(runBlocking { settings.get(MaxImageCacheSizeKey) })
                },
                first = get<SavedCovers>(),
            )
        }
        single {
            val koin = this
            AppStorage(images = { koin.get<ImageLoader>() }, dataFolder = get<AppPaths>().root)
        }
        single { Notices() }
    }

private fun youTubeModule() =
    module {
        // Windows' language, not the app language chosen in Settings, decides "system default".
        single { YouTubeSession(get(), AppLanguages.system, AccountStore(get<AppPaths>().accounts)) }
        // The sign-in browser (KCEF) loads only when someone signs in.
        single {
            val network = get<AppNetwork>()
            BrowserRuntime(get<AppPaths>().kcef, get<AppPaths>().kcefProfile, http = { network.client })
        } withOptions { onClose { it?.close() } }
        single { SyncRecordStore(File(get<AppPaths>().db, SyncRecordStore.FILE_NAME)) }
        single { RecentLikes() }
        single {
            SyncController(get(), YtmSync(get(), YouTubeMusicApi, get(), get()), get())
        } withOptions { onClose { it?.close() } }
        single { YtmWriteBack(get(), get(), YouTubeMusicApi, get(), get(), get()) } withOptions { onClose { it?.close() } }
        // Spotify (task 4.6): spotifycore's log and query-id refresher are set up here, once.
        single {
            SpotifyCoreWeb.install(get<AppPaths>().cache)
            SpotifySession(SpotifyAccountStore(get<AppPaths>().accounts))
        }
        single {
            val sync = get<SyncController>()
            SignInController(get(), get(), onAccountChanged = sync::accountChanged, spotify = get())
        } withOptions { onClose { it?.close() } }
    }

private fun searchModule() =
    module {
        single<SearchSource> { YouTubeSearchSource(get()) }
        single { SearchHistory(get()) }
        single { SearchController(get(), get()) }
    }

/**
 * The engine is created on the first song (loading libmpv takes a moment, so the controller
 * does it off the UI thread); both are closed when Koin stops.
 */
private fun playerModule() =
    module {
        single<PlayerEngine> { MpvPlayerEngine.create() } withOptions { onClose { it?.close() } }
        single {
            val koin = this
            PlayerController(
                // A downloaded song plays from its file; everything else is streamed.
                streams = OfflineStreamSource(get(), SettingsStreamSource(get(), get(), get(), get())),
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
                file = File(get<AppPaths>().root, "queue.json"),
                settings = get(),
                filter = { saved ->
                    val filter = library.currentFilter()
                    saved.filtered { filter.allows(it) }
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
                    youTube.prepare()
                    val found = api.queue(WatchEndpoint(videoId = songId))
                    library.currentFilter().apply(found).map { it.toTrack() }
                },
                enabled = get<SettingsStore>().observe(AutoLoadMoreKey, true),
                busy = get<QueueFiller>().filling,
            )
        } withOptions { onClose { it?.close() } }
    }

/** What is saved: likes, history and (later) playlists. The database opens on first use. */
private fun libraryModule() =
    module {
        single { Library(get(), get(), get(), writeBack = get()) } withOptions { onClose { it?.close() } }
        single { DownloadStore(get<AppPaths>().downloads, get()) }
        single { SavedCovers(File(get<AppPaths>().downloads, "covers"), get<AppNetwork>().calls) }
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
private fun onlineModule() =
    module {
        single<OnlineApi> { YouTubeOnlineApi(get()) }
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
                youTube.prepare()
                YouTube
                    .search(query, SearchFilter.FILTER_SONG)
                    .getOrThrow()
                    .items
                    .filterIsInstance<SongItem>()
            }
        }
        single { Online(get(), get(), get(), get(), get()) }
        // Copying a Spotify playlist (task 7.3). Nothing is read until someone asks for a copy.
        single {
            val spotify = get<SpotifySession>()
            val matcher = get<SpotifyMatcher>()
            PlaylistCopyController(
                PlaylistCopier(
                    reader = { id -> spotify.playlistTracks(id).getOrThrow() },
                    resolve = matcher::match,
                    writer = PlaylistCopyWriter(get(), InnerTubePlaylists(get())),
                ),
            )
        } withOptions { onClose { it?.close() } }
        // The announcements (task 5.10); nothing is asked until the sidebar or the page wants them.
        single<NewsApi> { GitHubNewsApi(get<AppNetwork>().calls) }
        single { NewsController(get(), get()) } withOptions { onClose { it?.close() } }
        single {
            val youTube = get<YouTubeSession>()
            val settings = get<SettingsStore>()
            HomeController(get(), get(), reloadOn = combine(youTube.accountState, settings.contentChoices, ::Pair))
        } withOptions { onClose { it?.close() } }
    }

/** Lyrics (Phase 6). Nothing connects until lyrics are asked for. */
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

/** The update check (task 7.5). Nothing is asked until the window has shown. */
private fun updateModule() =
    module {
        single { UpdateChecker(GitHubUpdateApi(get<AppNetwork>().calls), get(), appVersion) } withOptions { onClose { it?.close() } }
    }

/** Last.fm and ListenBrainz (Phase 7). Nothing connects until the user signs in and plays music. */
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
        // PoTokens (task 4.2): the BotGuard page opens in the sign-in browser only when a
        // client that needs a token is about to be asked, and closes after 5 quiet minutes.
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

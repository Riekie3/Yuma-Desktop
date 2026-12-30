/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// What ui/lyrics and ui/settings ask of the services (step R1.7). Signing in with a browser comes
// with step R7.1: until then only a pasted cookie and the saved accounts.
package app.yumadesktop.brain.topics

import app.yumadesktop.youtube.AccountState
import app.yumadesktop.account.SignInController
import app.yumadesktop.account.SignInMethod
import app.yumadesktop.brain.*
import app.yumadesktop.download.DownloadStore
import app.yumadesktop.brain.Covers
import app.yumadesktop.lyrics.LyricsController
import app.yumadesktop.lyrics.LyricsTranslation
import app.yumadesktop.lyrics.SongLyrics
import app.yumadesktop.lyrics.language.translatorLanguages
import app.yumadesktop.player.Track
import app.yumadesktop.playlistcopy.PlaylistCopyController
import app.yumadesktop.playlistcopy.PlaylistCopyDestination
import app.yumadesktop.playlistcopy.PlaylistCopyRequest
import app.yumadesktop.playlistcopy.PlaylistCopySource
import app.yumadesktop.playlistcopy.PlaylistCopyState
import app.yumadesktop.scrobble.LastFmProblem
import app.yumadesktop.scrobble.LastFmSignIn
import app.yumadesktop.scrobble.ListenBrainzException
import app.yumadesktop.scrobble.ScrobbleServices
import app.yumadesktop.settings.EnableLastFMScrobblingKey
import app.yumadesktop.settings.ListenBrainzEnabledKey
import app.yumadesktop.spotify.SpotifySession
import app.yumadesktop.spotify.SpotifyState
import app.yumadesktop.sync.SyncController
import app.yumadesktop.update.ReleaseInfo
import app.yumadesktop.update.UpdateCheck
import app.yumadesktop.update.UpdateChecker
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
internal class ServiceTopics(
    private val app: App,
    private val out: (ByteArray) -> Unit,
    private val collectors: AtomicInteger,
) {
    private val signIn get() = app.koin.get<SignInController>()
    private val sync get() = app.koin.get<SyncController>()
    private val youTube get() = app.koin.get<YouTubeSession>()
    private val spotify get() = app.koin.get<SpotifySession>()
    private val scrobbling get() = app.koin.get<ScrobbleServices>()
    private val copy get() = app.koin.get<PlaylistCopyController>()
    private val updates get() = app.koin.get<UpdateChecker>()
    private val lyrics get() = app.koin.get<LyricsController>()

    /** The Last.fm sign-in waiting for its "lastfm_finish"; its token stays here. */
    @Volatile
    private var lastFm: LastFmSignIn? = null

    fun watch(watch: ServiceWatch): Job {
        fun <T> send(
            serializer: KSerializer<T>,
            values: Flow<T>,
        ) = app.stream(out, collectors, watch.sub, serializer, values)

        return when (watch) {
            is WatchLyrics -> send(LyricsValue.serializer(), lyrics(watch.song))
            is WatchAccounts -> {
                later { youTube.loadAccount() }
                send(
                    AccountsValue.serializer(),
                    combine(youTube.accountState, youTube.savedAccounts) { state, saved ->
                        AccountsValue(
                            state =
                                when (state) {
                                    AccountState.Unknown -> "unknown"
                                    AccountState.SignedOut -> "signed_out"
                                    is AccountState.SignedIn -> "signed_in"
                                },
                            id = (state as? AccountState.SignedIn)?.id,
                            accounts =
                                saved.map {
                                    AccountRow(
                                        it.id, it.profile.name, it.profile.email, it.profile.channelHandle,
                                        it.profile.thumbnailUrl, it.isActive, it.ytmSync, it.selectedPlaylists.sorted(),
                                        it.profile.method == SignInMethod.BROWSER,
                                    )
                                },
                        )
                    },
                )
            }
            is WatchSignIn ->
                send(SignInValue.serializer(), combine(signIn.state, signIn.service) { state, service -> signInValue(state, service.name) })
            is WatchSync ->
                send(
                    SyncValue.serializer(),
                    combine(sync.state, sync.playlists) { state, playlists ->
                        val summary = (state as? SyncController.State.Done)?.summary
                        SyncValue(
                            state =
                                when (state) {
                                    SyncController.State.Idle -> "idle"
                                    is SyncController.State.Running -> "running"
                                    is SyncController.State.Done -> "done"
                                    SyncController.State.Failed -> "failed"
                                },
                            part = (state as? SyncController.State.Running)?.part?.name,
                            counts = summary?.counts?.mapKeys { it.key.name }.orEmpty(),
                            failed = summary?.failed?.map { it.name }.orEmpty(),
                            skipped = summary?.skipped ?: 0,
                            playlists = playlists.map { SyncPlaylistRow(it.browseId, it.name) },
                        )
                    },
                )
            is WatchSpotify -> {
                later { spotify.load() }
                send(
                    SpotifyValue.serializer(),
                    spotify.state.map { state ->
                        when (state) {
                            SpotifyState.Unknown -> SpotifyValue("unknown", null, null, false)
                            SpotifyState.SignedOut -> SpotifyValue("signed_out", null, null, false)
                            is SpotifyState.SignedIn -> 
                                SpotifyValue(
                                    "signed_in",
                                    state.profile.name,
                                    state.profile.avatarUrl,
                                    state.profile.method == SignInMethod.BROWSER,
                                )
                        }
                    },
                )
            }
            is WatchScrobble -> {
                later { scrobbling.load() }
                send(
                    ScrobbleValue.serializer(),
                    scrobbling.accounts.map {
                        ScrobbleValue(
                            it.lastFmConfigured,
                            it.lastFmUser.takeIf { _ -> it.lastFmConnected },
                            it.listenBrainzUser.takeIf { _ -> it.listenBrainzConnected },
                        )
                    },
                )
            }
            is WatchPlaylistCopy -> send(CopyValue.serializer(), copy.state.map(::copyValue))
            is WatchUpdate -> send(UpdateValue.serializer(), updates.available.map { UpdateValue(it?.let(::release)) })
            is WatchStorage -> send(StorageValue.serializer(), storage())
        }
    }

    fun command(command: ServiceCommand) {
        when (command) {
            is LyricsSearchAgain -> lyrics.searchAgain(command.song)
            is Translate -> lyrics.setTranslating(command.on)
            is SignInCookie ->
                if (command.service == "spotify") {
                    signIn.signInToSpotifyWithCookie(command.cookie)
                } else {
                    signIn.signInWithCookie(command.cookie)
                }
            SignInCancel -> signIn.cancel()
            is SignInWithBrowser ->
                if (command.service == "spotify") signIn.signInToSpotify() else signIn.signInWithBrowser()
            is SwitchAccount -> signIn.switchAccount(command.id)
            SignOut -> signIn.signOut()
            is RemoveAccount -> signIn.removeAccount(command.id)
            SpotifySignOut -> signIn.signOutOfSpotify()
            SyncNow -> sync.syncNow()
            SyncStop -> sync.stop()
            is SyncEnabled -> sync.setEnabled(command.id, command.enabled)
            is SyncPlaylists -> sync.choosePlaylists(command.id, command.ids.toSet())
            is LastFmKeys -> later { scrobbling.saveLastFmKeys(command.key, command.secret) }
            LastFmSignOut -> later { scrobbling.lastFmSignOut() }
            ListenBrainzSignOut -> later { scrobbling.listenBrainzSignOut() }
            is CopyStart -> startCopy(command)
            CopyRetry -> copy.retry()
            CopyDismiss -> copy.dismiss()
            UpdateDismiss -> updates.dismiss()
        }
    }

    suspend fun ask(ask: ServiceAsk): JsonElement =
        when (ask) {
            is AskSpotifyPlaylists -> {
                val found = spotify.playlists().getOrElse { throw AskFailed("NETWORK") }
                json(
                    SpotifyListsAnswer.serializer(),
                    SpotifyListsAnswer(found.map { SpotifyList(it.id, it.name, it.owner, it.trackCount, it.imageUrl) }),
                )
            }
            is AskLastFmStart -> {
                val started = scrobbling.startLastFmSignIn().getOrElse { throw AskFailed(lastFmCode(it)) }
                lastFm = started
                json(AddressAnswer.serializer(), AddressAnswer(started.url))
            }
            is AskLastFmFinish -> {
                val waiting = lastFm ?: throw AskFailed("FAILED")
                val name = scrobbling.finishLastFmSignIn(waiting).getOrElse { throw AskFailed(lastFmCode(it)) }
                lastFm = null
                app.settings.set(EnableLastFMScrobblingKey, true)
                json(NameAnswer.serializer(), NameAnswer(name))
            }
            is AskListenBrainz -> {
                val name =
                    scrobbling.connectListenBrainz(ask.token).getOrElse {
                        throw AskFailed(if (it is ListenBrainzException) "BAD_TOKEN" else "NO_CONNECTION")
                    }
                app.settings.set(ListenBrainzEnabledKey, true)
                json(NameAnswer.serializer(), NameAnswer(name))
            }
            is AskUpdateCheck -> {
                val found = updates.checkNow()
                json(
                    UpdateAnswer.serializer(),
                    when (found) {
                        is UpdateCheck.Newer -> UpdateAnswer("newer", release(found.release))
                        UpdateCheck.UpToDate -> UpdateAnswer("up_to_date", null)
                        UpdateCheck.Failed -> UpdateAnswer("failed", null)
                    },
                )
            }
            is AskTranslatorLanguages ->
                withContext(Dispatchers.IO) {
                    json(LanguagesAnswer.serializer(), LanguagesAnswer(translatorLanguages().map { Language(it.first, it.second) }))
                }
        }

    private fun later(work: suspend () -> Unit) {
        app.scope.launch(Dispatchers.IO) { work() }
    }

    private fun <T> json(
        serializer: KSerializer<T>,
        value: T,
    ): JsonElement = wireJson.encodeToJsonElement(serializer, value)

    private fun lastFmCode(error: Throwable): String =
        when ((error as? LastFmProblem)?.code) {
            null -> "NO_CONNECTION"
            14 -> "NOT_ALLOWED"
            4, 10, 26 -> "BAD_KEY"
            else -> "FAILED"
        }

    private fun release(info: ReleaseInfo) = Release(info.version, info.pageUrl)

    /** The current line is not here: the window works it out from the position. */
    private fun lyrics(song: Track): Flow<LyricsValue> =
        lyrics.lyrics(song).flatMapLatest { found ->
            when (found) {
                SongLyrics.Loading -> flowOf(LyricsValue(song.id, "loading", false, "off", emptyList()))
                SongLyrics.NotFound -> flowOf(LyricsValue(song.id, "not_found", false, "off", emptyList()))
                is SongLyrics.Found ->
                    combine(
                        lyrics.translation(song, found),
                        lyrics.romanizations(found).onStart { emit(emptyMap()) },
                    ) { translation, romanized ->
                        val translated = (translation as? LyricsTranslation.Done)?.lines.orEmpty()
                        LyricsValue(
                            id = song.id,
                            state = "found",
                            synced = found.synced,
                            translating =
                                when (translation) {
                                    LyricsTranslation.Off -> "off"
                                    LyricsTranslation.Working -> "working"
                                    is LyricsTranslation.Done -> "done"
                                    LyricsTranslation.Failed -> "failed"
                                },
                            lines =
                                found.lines.mapIndexed { index, line ->
                                    LyricsLine(
                                        time = line.time,
                                        text = line.text,
                                        duration = line.durationMs,
                                        instrumental = line.isInstrumental,
                                        agent = line.agent,
                                        words = line.words?.map { LyricsWord(it.text, it.startTime, it.endTime, it.isBackground) },
                                        translation = translated[index],
                                        romanized = romanized[index],
                                    )
                                },
                        )
                    }
            }
        }

    private fun signInValue(
        state: SignInController.State,
        service: String,
    ): SignInValue {
        val (name, done, total) =
            when (state) {
                SignInController.State.Idle -> Triple("idle", 0L, 0L)
                is SignInController.State.ConfirmDownload -> Triple("confirm_download", 0L, state.downloadBytes)
                is SignInController.State.Downloading -> Triple("downloading", state.doneBytes, state.totalBytes)
                SignInController.State.Preparing -> Triple("preparing", 0L, 0L)
                SignInController.State.InBrowser -> Triple("in_browser", 0L, 0L)
                SignInController.State.Checking -> Triple("checking", 0L, 0L)
                is SignInController.State.Failed -> Triple("failed", 0L, 0L)
            }
        val problem = (state as? SignInController.State.Failed)?.problem?.name
        return SignInValue(name, service.lowercase(), problem, done, total)
    }

    private fun copyValue(state: PlaylistCopyState): CopyValue {
        val idle = CopyValue("idle", null, 0, 0, null, null, 0, emptyList())
        return when (state) {
            PlaylistCopyState.Idle -> idle
            is PlaylistCopyState.Running ->
                idle.copy(
                    state = "running",
                    stage = state.progress.stage.name,
                    completed = state.progress.completed,
                    total = state.progress.total,
                )
            is PlaylistCopyState.Success ->
                idle.copy(
                    state = "success",
                    total = state.result.total,
                    playlistId = state.result.playlistId,
                    name = state.result.name,
                    added = state.result.added,
                    failed = state.result.failed.map { CopyFailureRow(it.title, it.artist, it.reason.name) },
                )
            is PlaylistCopyState.Failure ->
                idle.copy(state = "failure", failed = state.failed.map { CopyFailureRow(it.title, it.artist, it.reason.name) })
        }
    }

    private fun startCopy(command: CopyStart) {
        val destination =
            when (command.destination) {
                "youtube" -> PlaylistCopyDestination.NewYouTube(command.target)
                "local" -> PlaylistCopyDestination.NewLocal(command.target)
                else -> PlaylistCopyDestination.Existing(command.target)
            }
        copy.start(PlaylistCopyRequest(PlaylistCopySource(command.playlistId, command.name, command.picture), destination))
    }

    /** Looked at again when pictures are cleared or songs are downloaded or removed. */
    private val storageChanged = MutableStateFlow(0)

    fun storageChanged() {
        storageChanged.value++
    }

    private fun storage(): Flow<StorageValue> {
        val downloads = app.koin.get<DownloadStore>()
        val covers = app.koin.get<Covers>()
        return combine(storageChanged, downloads.downloadedIds) { _, _ ->
            StorageValue(
                dataFolder = app.paths.root.path,
                pictureBytes = covers.used(),
                pictureLimit = covers.allowed(),
                downloadBytes = downloads.usedBytes(),
                freeBytes = downloads.freeBytes(),
            )
        }
    }
}

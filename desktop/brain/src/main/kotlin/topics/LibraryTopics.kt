/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// What ui/library, ui/history and ui/stats ask of the services (step R1.6).
package app.yumadesktop.brain.topics

import app.yumadesktop.player.TrackArtist
import app.yumadesktop.data.db.entities.Album
import app.yumadesktop.data.db.entities.ArtistEntity
import app.yumadesktop.data.db.entities.AlbumEntity
import app.yumadesktop.brain.*
import app.yumadesktop.data.db.entities.Artist
import app.yumadesktop.data.db.entities.Playlist
import app.yumadesktop.data.db.entities.Song
import app.yumadesktop.data.db.entities.TagEntity
import app.yumadesktop.download.DownloadItem
import app.yumadesktop.download.DownloadStatus
import app.yumadesktop.download.DownloadStore
import app.yumadesktop.download.Downloads
import app.yumadesktop.library.ArtistBlockRequest
import app.yumadesktop.library.AutoPlaylistKind
import app.yumadesktop.library.Library
import app.yumadesktop.library.SongFilter
import app.yumadesktop.library.SpeedDialItem
import app.yumadesktop.library.SpeedDialPin
import app.yumadesktop.library.SpeedDialPinType
import app.yumadesktop.library.toTrack
import app.yumadesktop.data.constants.SongSortType
import app.yumadesktop.online.OnlineApi
import app.yumadesktop.player.Track
import app.yumadesktop.settings.AppLanguageKey
import app.yumadesktop.settings.SYSTEM_DEFAULT
import app.yumadesktop.stats.StatOption
import app.yumadesktop.stats.StatPeriod
import app.yumadesktop.stats.StatsController
import app.yumadesktop.stats.listenedTime
import app.yumadesktop.stats.stepsBackTo
import app.yumadesktop.stats.timeSpan
import app.yumadesktop.ui.language.AppLanguages
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/** [TopicEvent] with the value still typed: a long list is turned into text once, not twice. */
@Serializable
internal data class Typed<T>(
    val sub: Int,
    val v: T,
)

/** How many rows the Stats page lists of each kind (`StatsScreen.kt`, LONG_LIST). */
private const val LONG_LIST = 50

/** Changes of the download queue are sent at most four times a second. */
private const val PROGRESS_MS = 250L

/**
 * Sends each new value of [values] to the window as the topic [sub]. Equal values are compared
 * before they are written, and the last one always arrives.
 */
internal fun <T> App.stream(
    out: (ByteArray) -> Unit,
    collectors: AtomicInteger,
    sub: Int,
    serializer: KSerializer<T>,
    values: Flow<T>,
    joinMs: Long = 50,
): Job =
    scope.launch {
        values
            .onStart { collectors.incrementAndGet() }
            .onCompletion { collectors.decrementAndGet() }
            .distinctUntilChanged()
            .conflate()
            .collect {
                out.send(Typed.serializer(serializer), Typed(sub, it))
                delay(joinMs)
            }
    }

@OptIn(ExperimentalCoroutinesApi::class)
internal class LibraryTopics(
    private val app: App,
    private val out: (ByteArray) -> Unit,
    private val collectors: AtomicInteger,
) {
    private val library get() = app.koin.get<Library>()
    private val downloads get() = app.koin.get<Downloads>()
    private val database get() = library.database

    fun watch(watch: LibraryWatch): Job {
        fun <T> send(
            serializer: KSerializer<T>,
            values: Flow<T>,
            joinMs: Long = 50,
        ) = app.stream(out, collectors, watch.sub, serializer, values, joinMs)

        fun songs(
            title: Flow<String?>,
            songs: Flow<List<Track>>,
        ) = send(SongsValue.serializer(), combine(title, songs, ::SongsValue))

        fun cards(values: Flow<List<Card>>) = send(CardsValue.serializer(), values.map(::CardsValue))

        return when (watch) {
            is WatchLibrarySongs ->
                songs(flowOf(null), library.browse.songs(watch.filter, watch.sort, watch.descending).tracks())
            is WatchLibraryAlbums ->
                cards(
                    combine(
                        library.browse.albums(watch.sort, watch.descending, watch.filter),
                        library.bookmarks.savedAlbumIds.onStart { emit(emptySet()) },
                        database.allAlbumsForDownloads(),
                        library.browse.songs(SongFilter.LIBRARY, SongSortType.CREATE_DATE, true),
                    ) { albums, saved, entries, librarySongs ->
                        // An album's own entry, when it has one; else its artists are those of its songs.
                        val byId = entries.associateBy { it.album.id }
                        val songArtists = librarySongs.groupBy { it.song.albumId }
                        albums.map { album ->
                            val entry = byId[album.id]
                            val artists = entry?.artists.orEmpty().ifEmpty { songArtists[album.id]?.firstOrNull()?.artists.orEmpty() }
                            albumCard(album.id, album.title, album.thumbnailUrl, album.songCount, album.id in saved, entry?.album, artists)
                        }
                    },
                )
            is WatchLibraryArtists ->
                cards(library.browse.artists(watch.sort, watch.descending, watch.filter).map { list -> list.map { artistCard(it) } })
            is WatchLibraryPlaylists -> {
                val wanted =
                    if (watch.tags.isEmpty()) flowOf(null) else library.tags.playlistsWithAny(watch.tags).map { it }
                send(
                    PlaylistsValue.serializer(),
                    combine(library.playlists.all(watch.sort, watch.descending), wanted) { all, only ->
                        PlaylistsValue(
                            all.filter { only == null || it.id in only }.map {
                                PlaylistCard(
                                    playlistCard(it),
                                    it.thumbnails.take(4),
                                    it.playlist.browseId,
                                )
                            },
                        )
                    },
                )
            }
            is WatchAutoPlaylist ->
                songs(
                    flowOf(null),
                    when (watch.kind) {
                        AutoPlaylistKind.LIKED ->
                            library.browse.songs(SongFilter.LIKED, SongSortType.CREATE_DATE, descending = true).tracks()
                        AutoPlaylistKind.TOP -> library.browse.topSongs(watch.period).tracks()
                        AutoPlaylistKind.DOWNLOADED -> library.browse.downloadedSongs(watch.sort, watch.descending).tracks()
                        AutoPlaylistKind.DISLIKED -> library.dislikes.tracks
                    },
                )
            is WatchLibraryAlbum ->
                songs(database.album(watch.id).map { it?.album?.title }, library.browse.albumSongs(watch.id).tracks())
            is WatchLibraryArtist ->
                songs(database.artist(watch.id).map { it?.artist?.name }, library.browse.artistSongs(watch.id).tracks())
            is WatchPlaylist ->
                send(
                    PlaylistValue.serializer(),
                    combine(library.playlists.playlist(watch.id), library.playlists.songs(watch.id)) { playlist, songs ->
                        PlaylistValue(
                            found = playlist != null,
                            name = playlist?.playlist?.name.orEmpty(),
                            editable = playlist?.playlist?.isEditable == true,
                            browseId = playlist?.playlist?.browseId,
                            picture = playlist?.thumbnails?.firstOrNull(),
                            entries = songs.map { PlaylistEntry(it.map.id, it.song.toTrack()) },
                        )
                    },
                )
            is WatchEditablePlaylists ->
                cards(
                    library.playlists.editable.map { all ->
                        all.map { playlistCard(it) }
                    },
                )
            is WatchTags -> send(TagsValue.serializer(), tags())
            is WatchSpeedDial ->
                send(
                    PinsValue.serializer(),
                    combine(
                        library.speedDial.items,
                        library.bookmarks.savedAlbumIds.onStart { emit(emptySet()) },
                        database.allAlbumsForDownloads(),
                    ) { items, saved, entries ->
                        val byId = entries.associateBy { it.album.id }
                        PinsValue(items.map { pinCard(it, saved, byId) })
                    },
                )
            is WatchBlockedArtists ->
                cards(
                    library.artistBlocks.blocked.map { list ->
                        list.map { card(it.id, CardKind.ARTIST, it.name, emptyList(), it.thumbnailUrl, Click.Open(CardPage.LIBRARY_ARTIST, it.id)) }
                    },
                )
            is WatchSongMarks -> marks(watch.sub)
            is WatchDownloads ->
                send(
                    DownloadsValue.serializer(),
                    downloads.queue.map { state ->
                        DownloadsValue(
                            state.items.map { DownloadRow(it.track, it.state(), it.percent(), it.problem?.name) },
                            state.stopped?.name,
                        )
                    },
                    PROGRESS_MS,
                )
            is WatchHistory ->
                send(
                    HistoryValue.serializer(),
                    combine(library.history.events, appLocale()) { events, locale ->
                        val fmt = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
                        HistoryValue(
                            events.map {
                                PlayRow(
                                    it.event.id,
                                    it.event.timestamp.toLocalDate().toString(),
                                    fmt.format(it.event.timestamp),
                                    it.song.toTrack(),
                                )
                            },
                        )
                    },
                )
            is WatchStats -> stats(watch)
        }
    }

    fun command(command: LibraryCommand) {
        when (command) {
            is Like -> library.likes.toggle(command.song)
            is Dislike -> library.dislikes.toggle(command.song)
            is SaveAlbum -> library.bookmarks.toggleSavedAlbum(command.id)
            is SaveArtist -> library.bookmarks.toggleSavedArtist(command.id)
            is BlockArtist -> library.artistBlocks.setBlocked(ArtistBlockRequest(command.id, command.name, command.blocked))
            is PlaylistCreate -> library.playlists.create(command.name, command.songs)
            is PlaylistRename -> library.playlists.rename(command.id, command.name)
            is PlaylistDelete -> library.playlists.delete(command.id)
            is PlaylistUnsave ->
                later { library.playlists.playlist(command.id).first()?.let { library.playlists.removeSaved(it.playlist) } }
            is PlaylistAdd -> library.playlists.add(command.id, command.songs)
            is PlaylistRemove ->
                later {
                    database.playlistSongMaps(command.id, 0).firstOrNull { it.id == command.key }?.let { library.playlists.remove(it) }
                }
            is PlaylistMove -> later { move(command) }
            is TagSave ->
                later {
                    val tag = command.id?.let { tag(it) }
                    when {
                        command.id == null -> library.tags.create(command.name, command.color, command.playlist)
                        tag != null -> library.tags.update(tag, command.name, command.color)
                    }
                }
            is TagDelete -> later { tag(command.id)?.let { library.tags.delete(it) } }
            is TagSet -> library.tags.setTagged(command.playlist, command.tag, command.tagged)
            is Pin -> pin(command)
            is Download -> downloads.download(command.songs)
            is DownloadPause -> downloads.pause(command.ids)
            is DownloadResume -> downloads.resume(command.ids)
            is DownloadRemove -> downloads.remove(command.ids)
            DownloadPauseAll -> downloads.pauseAll()
            DownloadResumeAll -> downloads.resumeAll()
            DownloadRemoveAll -> later { downloads.removeAll() }
            is HistoryRemove -> library.history.remove(command.event)
            HistoryClear -> library.history.clear()
        }
    }

    private fun appLocale(): Flow<Locale> =
        library.settings.data
            .map { prefs -> AppLanguages.localeOf(prefs[AppLanguageKey] ?: SYSTEM_DEFAULT) }
            .distinctUntilChanged()

    private fun later(work: suspend () -> Unit) {
        app.scope.launch { work() }
    }

    private suspend fun tag(id: String): TagEntity? = library.tags.tags.first().firstOrNull { it.id == id }

    private suspend fun move(command: PlaylistMove) {
        val maps = database.playlistSongMaps(command.id, 0).sortedBy { it.position }
        val from = maps.indexOfFirst { it.id == command.from }
        if (from < 0) return
        val before = if (command.before == null) maps.size else maps.indexOfFirst { it.id == command.before }
        if (before < 0) return
        // The entry's place once it has been taken out of where it was.
        val to = if (from < before) before - 1 else before
        library.playlists.move(command.id, maps[from].position, maps[to].position)
    }

    private fun pin(command: Pin) {
        val kind = SpeedDialPinType.from(command.kind) ?: return
        val song = command.song
        if (kind == SpeedDialPinType.SONG && song != null) {
            library.speedDial.toggle(song)
        } else {
            library.speedDial.toggle(SpeedDialPin(kind, command.id))
        }
    }

    private fun Flow<List<Song>>.tracks(): Flow<List<Track>> = map { songs -> songs.map { it.toTrack() } }

    private fun tags(): Flow<TagsValue> =
        library.tags.tags.flatMapLatest { tags ->
            val values = tags.map { TagValue(it.id, it.name, it.color) }
            if (tags.isEmpty()) {
                flowOf(TagsValue(values, emptyMap()))
            } else {
                combine(tags.map { tag -> library.tags.playlistsWithAny(listOf(tag.id)).map { tag.id to it } }) { pairs ->
                    val of = sortedMapOf<String, MutableList<String>>()
                    for ((tag, playlists) in pairs) for (playlist in playlists) of.getOrPut(playlist) { mutableListOf() }.add(tag)
                    TagsValue(values, of)
                }
            }
        }

    /** All marks once, then only the differences; the topic's values are never joined away. */
    private fun marks(sub: Int): Job {
        class Marks(
            val liked: Set<String>,
            val disliked: Set<String>,
            val downloaded: Set<String>,
            val waiting: Map<String, WaitingMark>,
        )
        val values =
            combine(
                database.likedSongIds().map { it.toSet() },
                library.dislikes.ids,
                app.koin.get<DownloadStore>().downloadedIds,
                downloads.queue.map { state ->
                    state.items.associate { it.track.id to WaitingMark(it.track.id, it.state(), it.percent()) }
                },
                ::Marks,
            )
        return app.scope.launch {
            var last: Marks? = null
            values
                .onStart { collectors.incrementAndGet() }
                .onCompletion { collectors.decrementAndGet() }
                .conflate()
                .collect { now ->
                    val before = last
                    val change =
                        SongMarksValue(
                            reset = before == null,
                            liked = (now.liked - before?.liked.orEmpty()).toList(),
                            unliked = (before?.liked.orEmpty() - now.liked).toList(),
                            disliked = (now.disliked - before?.disliked.orEmpty()).toList(),
                            undisliked = (before?.disliked.orEmpty() - now.disliked).toList(),
                            downloaded = (now.downloaded - before?.downloaded.orEmpty()).toList(),
                            undownloaded = (before?.downloaded.orEmpty() - now.downloaded).toList(),
                            waiting = now.waiting.values.filter { before?.waiting?.get(it.id) != it },
                            settled = (before?.waiting?.keys.orEmpty() - now.waiting.keys).toList(),
                        )
                    last = now
                    val nothing =
                        !change.reset &&
                            listOf(
                                change.liked, change.unliked, change.disliked, change.undisliked,
                                change.downloaded, change.undownloaded, change.waiting, change.settled,
                            ).all { it.isEmpty() }
                    if (!nothing) {
                        out.send(Typed.serializer(SongMarksValue.serializer()), Typed(sub, change))
                        delay(PROGRESS_MS)
                    }
                }
        }
    }

    private fun stats(watch: WatchStats): Job {
        val controller = StatsController(database)
        var filled = false
        val values =
            controller.firstPlay.distinctUntilChanged().flatMapLatest { first ->
                val now = LocalDateTime.now()
                val steps =
                    if (watch.option == StatOption.CONTINUOUS) {
                        StatPeriod.entries.size
                    } else {
                        first?.let { stepsBackTo(watch.option, it) } ?: 1
                    }
                val years = (now.year downTo (first?.year ?: now.year).coerceIn(now.year - 50, now.year)).toList()
                controller.stats(timeSpan(watch.option, watch.index, now)).map { stats ->
                    val artists = stats.artists.take(LONG_LIST)
                    // Once per watch: the pictures some artists still lack. A change brings new values.
                    if (!filled && app.hooks.online) {
                        filled = true
                        app.scope.launch { controller.fillPictures(artists, app.koin.get<OnlineApi>()) }
                    }
                    StatsValue(
                        steps = steps,
                        years = years,
                        plays = stats.plays,
                        time = listenedTime(stats.time),
                        songs = stats.songs.take(LONG_LIST).map { RankedSong(it.song.toTrack(), it.plays, listenedTime(it.time)) },
                        artists =
                            artists.map {
                                RankedCard(artistCard(it), it.songCount, listenedTime(it.timeListened?.toLong() ?: 0))
                            },
                                albums =
                                    stats.albums.take(LONG_LIST).map {
                                        RankedCard(
                                            albumCard(
                                                it.album.id,
                                                it.album.title,
                                                it.album.thumbnailUrl,
                                                it.album.songCount,
                                                it.album.bookmarkedAt != null,
                                                it.album,
                                                it.artists,
                                            ),
                                            it.songCountListened ?: 0,
                                            listenedTime(it.timeListened ?: 0),
                                        )
                                    },
                        byHour = stats.byHour,
                        byDay = stats.byDay,
                        byHourText = stats.byHour.map(::listenedTime),
                        byDayText = stats.byDay.map(::listenedTime),
                    )
                }
            }
        return app.stream(out, collectors, watch.sub, StatsValue.serializer(), values)
    }

    private fun pinCard(
        item: SpeedDialItem,
        savedAlbums: Set<String>,
        entries: Map<String, Album>,
    ): PinCard =
        PinCard(
            item.pin.type.value,
            when (item) {
                is SpeedDialItem.OfSong -> {
                    val track = item.song.toTrack()
                    card(track.id, CardKind.SONG, track.title, listOf(LinePart.Text(track.artists)), track.thumbnailUrl, Click.Play(track))
                }
                is SpeedDialItem.OfAlbum ->
                    albumCard(
                        item.album.id,
                        item.album.title,
                        item.album.thumbnailUrl,
                        item.album.songCount,
                        item.album.id in savedAlbums,
                        entries[item.album.id]?.album,
                        entries[item.album.id]?.artists.orEmpty(),
                    )
                is SpeedDialItem.OfArtist -> artistCard(item.artist)
                is SpeedDialItem.OfPlaylist ->
                    item.playlist.let { playlistCard(it) }
            },
        )

    private fun albumCard(
        id: String,
        title: String,
        picture: String?,
        songs: Int,
        saved: Boolean,
        entry: AlbumEntity?,
        artists: List<ArtistEntity>,
    ) = card(id, CardKind.ALBUM, title, count(songs), picture, Click.Open(CardPage.LIBRARY_ALBUM, id), saved = saved).copy(
        artists = artists.map { TrackArtist(it.id, it.name) },
        // Without an entry of its own there is nothing to save (`Menus.kt::AlbumMenu`).
        editable = entry == null,
        link = entry?.playlistId?.let { "https://music.youtube.com/playlist?list=$it" },
    )

    private fun artistCard(artist: Artist) =
        card(
            artist.id,
            CardKind.ARTIST,
            artist.title,
            count(artist.songCount),
            artist.artist.thumbnailUrl,
            Click.Open(CardPage.LIBRARY_ARTIST, artist.id),
            saved = artist.artist.bookmarkedAt != null,
        )

    private fun playlistCard(playlist: Playlist) =
        card(
            playlist.id,
            CardKind.PLAYLIST,
            playlist.title,
            count(playlist.songCount),
            playlist.thumbnails.firstOrNull(),
            Click.Open(CardPage.PLAYLIST, playlist.id),
        ).copy(link = playlist.playlist.browseId?.let { "https://music.youtube.com/playlist?list=$it" })

    private fun count(songs: Int) = listOf(LinePart.Word("desktop_song_count", listOf(songs.toString())))

    /** The marks are not on these cards: the window has them from "song_marks". */
    private fun card(
        id: String,
        kind: CardKind,
        title: String,
        line: List<LinePart>,
        picture: String?,
        click: Click,
        saved: Boolean = false,
    ) = Card(id, kind, title, line, picture, explicit = false, liked = false, saved = saved, downloaded = false, click = click)

    private fun DownloadItem.state(): MarkState =
        when (status) {
            DownloadStatus.QUEUED -> MarkState.WAITING
            DownloadStatus.RUNNING -> MarkState.RUNNING
            DownloadStatus.PAUSED -> MarkState.PAUSED
            DownloadStatus.FAILED -> MarkState.FAILED
        }

    private fun DownloadItem.percent(): Int? =
        total?.takeIf { it > 0 && status == DownloadStatus.RUNNING }?.let { (bytes * 100 / it).toInt().coerceIn(0, 100) }
}

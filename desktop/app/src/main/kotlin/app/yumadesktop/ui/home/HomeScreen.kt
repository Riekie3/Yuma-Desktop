/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/home/ @ 525b6cf.
 * Desktop: rows scroll with arrow buttons, speed dial wraps, hovering shows play.
 */
package app.yumadesktop.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yumadesktop.data.db.entities.Song
import app.yumadesktop.library.SpeedDialItem
import app.yumadesktop.library.toTrack
import app.yumadesktop.online.HomeController
import app.yumadesktop.online.HomeFeed
import app.yumadesktop.online.HomeShelves
import app.yumadesktop.online.SimilarShelf
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.player.toTrack
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.album
import app.yumadesktop.resources.artist
import app.yumadesktop.resources.desktop_load_failed
import app.yumadesktop.resources.desktop_load_failed_hint
import app.yumadesktop.resources.desktop_song_count
import app.yumadesktop.resources.desktop_speed_dial_empty
import app.yumadesktop.resources.forgotten_favorites
import app.yumadesktop.resources.keep_listening
import app.yumadesktop.resources.music_note
import app.yumadesktop.resources.play_all
import app.yumadesktop.resources.queue_music
import app.yumadesktop.resources.quick_picks
import app.yumadesktop.settings.QuickPicksDisplayMode
import app.yumadesktop.resources.refresh
import app.yumadesktop.resources.retry
import app.yumadesktop.resources.similar_to
import app.yumadesktop.resources.speed_dial
import app.yumadesktop.resources.sync
import app.yumadesktop.resources.your_youtube_playlists
import app.yumadesktop.ui.items.LibraryAlbumMenu
import app.yumadesktop.ui.items.LocalItemMenu
import app.yumadesktop.ui.items.LocalItemCard
import app.yumadesktop.ui.items.LocalPageActions
import app.yumadesktop.ui.items.PageActions
import app.yumadesktop.ui.items.Shelf
import app.yumadesktop.ui.items.SongShelf
import app.yumadesktop.ui.items.YtItemCard
import app.yumadesktop.ui.items.screen
import app.yumadesktop.ui.library.DownloadedShortcut
import app.yumadesktop.ui.library.EmptyList
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.library.TrackRow
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.yds.ChipsRow
import app.yumadesktop.ui.yds.Cover
import app.yumadesktop.ui.yds.GridItemPlaceholder
import app.yumadesktop.ui.yds.ListItemPlaceholder
import app.yumadesktop.ui.yds.NavigationTitle
import app.yumadesktop.ui.yds.ShimmerHost
import app.yumadesktop.ui.yds.TextPlaceholder
import app.yumadesktop.ui.yds.YdsGridItem
import app.yumadesktop.ui.yds.YumaEmptyState
import app.yumadesktop.ui.yds.YumaMood
import app.yumadesktop.ui.yds.coverShape
import re.muwmix.yuma.innertube.models.SongItem
import re.muwmix.yuma.innertube.pages.HomePage
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val SpeedDialWidth = 140.dp

/**
 * The home page: speed dial, what was played here, and the feed of YouTube Music from [home]
 * (without it, only speed dial).
 */
@Composable
fun HomeScreen(
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
    onOpen: (Screen) -> Unit,
    home: HomeController? = null,
    quickPicksMode: QuickPicksDisplayMode = QuickPicksDisplayMode.HERO,
) {
    val library = LocalLibrary.current ?: return
    val pinned by remember(library) { library.speedDial.items }.collectAsState(null)
    val actions = remember(nowPlayingId, onPlay, onOpen) { PageActions(nowPlayingId, onPlay, onOpen) }

    CompositionLocalProvider(LocalPageActions provides actions) {
        if (home == null) {
            val shown = pinned ?: return@CompositionLocalProvider
            if (shown.isEmpty()) {
                EmptyList(Res.drawable.music_note, stringResource(Res.string.desktop_speed_dial_empty))
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    item(key = "speed-dial") { SpeedDial(shown) }
                }
            }
        } else {
            HomeFeedPage(home, pinned.orEmpty(), quickPicksMode)
        }
    }
}

@Composable
private fun HomeFeedPage(
    home: HomeController,
    pinned: List<SpeedDialItem>,
    quickPicksMode: QuickPicksDisplayMode,
) {
    val feed by home.feed.collectAsState()
    val shelves by home.shelves.collectAsState()
    val similar by home.similar.collectAsState()
    val accountPlaylists by home.accountPlaylists.collectAsState()
    LaunchedEffect(home) { home.show() }

    val list = rememberLazyListState()
    LoadMoreAtEnd(list, feed, home::loadMore)

    // As on Android, a chosen filter shows only the matching rows from YouTube Music.
    val filtered = feed.selected != null

    LazyColumn(
        state = list,
        contentPadding = PaddingValues(bottom = 24.dp),
        modifier = Modifier.fillMaxSize().testTag("home-feed"),
    ) {
        item(key = "top") { TopRow(feed, home) }

        // Said at the top, so that it is seen above what this computer has by itself.
        if (feed.failed && !feed.loading) {
            item(key = "failed") {
                YumaEmptyState(
                    title = stringResource(Res.string.desktop_load_failed),
                    subtitle = stringResource(Res.string.desktop_load_failed_hint),
                    mood = YumaMood.Stress,
                    modifier = Modifier.fillMaxWidth().testTag("home-failed"),
                    action = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            TextButton(onClick = home::refresh, modifier = Modifier.testTag("home-retry")) {
                                Text(stringResource(Res.string.retry))
                            }
                            DownloadedShortcut()
                        }
                    },
                )
            }
        }

        if (!filtered) {
            if (shelves.quickPicks.isNotEmpty()) {
                item(key = "quick-picks") { QuickPicks(shelves.quickPicks, quickPicksMode) }
            }
            if (pinned.isNotEmpty()) {
                item(key = "speed-dial") { SpeedDial(pinned) }
            }
            if (shelves.keepListening.isNotEmpty()) {
                item(key = "keep-listening") { KeepListening(shelves) }
            }
            // One copy for the whole row: its count and keys must come from the same list.
            val playlists = accountPlaylists
            if (playlists.isNotEmpty()) {
                item(key = "account-playlists") {
                    Shelf(stringResource(Res.string.your_youtube_playlists), Modifier.testTag("account-playlists")) {
                        items(playlists.size, key = { "$it-${playlists[it].id}" }) { YtItemCard(playlists[it]) }
                    }
                }
            }
            if (shelves.forgottenFavorites.isNotEmpty()) {
                item(key = "forgotten") { Forgotten(shelves.forgottenFavorites) }
            }
            similar.forEachIndexed { index, shelf ->
                item(key = "similar-$index-${shelf.title}") { SimilarRow(shelf) }
            }
        }

        // The feed of YouTube Music.
        feed.sections.forEachIndexed { index, section ->
            item(key = "section-$index-${section.title}") { FeedSection(section) }
        }

        when {
            feed.loading -> item(key = "loading") { LoadingRows() }
            feed.loadingMore ->
                item(key = "more") {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(28.dp).testTag("home-loading-more"))
                    }
                }
        }
    }
}

/** Asks for the next part of the feed when the end comes into view. */
@Composable
private fun LoadMoreAtEnd(
    list: LazyListState,
    feed: HomeFeed,
    loadMore: () -> Unit,
) {
    val nearEnd by remember(list) {
        derivedStateOf {
            val info = list.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            last >= info.totalItemsCount - 3
        }
    }
    LaunchedEffect(nearEnd, feed.continuation, feed.loading, feed.loadingMore) {
        if (nearEnd && feed.continuation != null && !feed.loading && !feed.loadingMore) loadMore()
    }
}

/** Filter chips, and the refresh button. */
@Composable
private fun TopRow(
    feed: HomeFeed,
    home: HomeController,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            if (feed.chips.isNotEmpty()) {
                ChipsRow(
                    chips = feed.chips.map { it to it.title },
                    selected = feed.selected,
                    onSelect = home::select,
                    testTag = "home-chips",
                )
            }
        }
        IconButton(
            onClick = home::refresh,
            modifier = Modifier.padding(end = 12.dp).pointerHoverIcon(PointerIcon.Hand).testTag("home-refresh"),
        ) {
            Icon(painterResource(Res.drawable.sync), stringResource(Res.string.refresh))
        }
    }
}

/** A "play all" button for a row of songs. */
@Composable
internal fun PlayAll(
    testTag: String,
    play: () -> Unit,
) {
    TextButton(onClick = play, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag(testTag)) {
        Text(stringResource(Res.string.play_all))
    }
}

@Composable
private fun QuickPicks(
    songs: List<Song>,
    mode: QuickPicksDisplayMode,
) {
    val actions = LocalPageActions.current
    val tracks = remember(songs) { songs.map { it.toTrack() } }
    if (mode != QuickPicksDisplayMode.LIST) {
        QuickPicksCards(tracks, hero = mode == QuickPicksDisplayMode.HERO)
        return
    }
    SongShelf(
        title = stringResource(Res.string.quick_picks),
        songCount = tracks.size,
        modifier = Modifier.testTag("quick-picks"),
        actions = actions.play?.let { play -> { PlayAll("quick-picks-play") { play(tracks, PlayerController.FROM_START) } } },
    ) { width ->
        items(tracks.size, key = { tracks[it].id }) { index ->
            ShelfSong(tracks, index, width, "quick-pick")
        }
    }
}

@Composable
private fun Forgotten(songs: List<Song>) {
    val actions = LocalPageActions.current
    val tracks = remember(songs) { songs.map { it.toTrack() } }
    SongShelf(
        title = stringResource(Res.string.forgotten_favorites),
        songCount = tracks.size,
        actions = actions.play?.let { play -> { PlayAll("forgotten-play") { play(tracks, PlayerController.FROM_START) } } },
    ) { width ->
        items(tracks.size, key = { tracks[it].id }) { index ->
            ShelfSong(tracks, index, width, "forgotten-song")
        }
    }
}

/** One song in a [SongShelf]: a click plays the shelf from there. */
@Composable
private fun ShelfSong(
    tracks: List<Track>,
    index: Int,
    width: Dp,
    testTag: String,
) {
    val actions = LocalPageActions.current
    val track = tracks[index]
    Box(Modifier.width(width).height(60.dp), contentAlignment = Alignment.CenterStart) {
        TrackRow(
            track,
            playing = track.id == actions.nowPlayingId,
            onClick = actions.play?.let { play -> { play(tracks, index) } },
            testTag = testTag,
        )
    }
}

@Composable
private fun KeepListening(shelves: HomeShelves) {
    val songs = remember(shelves.keepListening) { shelves.keepListening.filterIsInstance<Song>() }
    Shelf(stringResource(Res.string.keep_listening)) {
        items(shelves.keepListening, key = { "${it.javaClass.simpleName}-${it.id}" }) { LocalItemCard(it, songs) }
    }
}

@Composable
private fun SimilarRow(shelf: SimilarShelf) {
    Shelf(
        title = shelf.title,
        label = stringResource(Res.string.similar_to),
        thumbnail = {
            Cover(
                shelf.picture,
                44.dp,
                shape = if (shelf.round) CircleShape else coverShape(radius = 8.dp),
                placeholder = if (shelf.round) Res.drawable.artist else Res.drawable.music_note,
            )
        },
    ) {
        items(shelf.items, key = { it.id }) { YtItemCard(it, shelf.items) }
    }
}

/** One row from YouTube Music. Rows that are only songs show as a block of songs. */
@Composable
private fun FeedSection(section: HomePage.Section) {
    val actions = LocalPageActions.current
    val open = section.endpoint?.let { endpoint -> { actions.open(endpoint.screen(section.title)) } }
    val songs = remember(section) { section.items.filterIsInstance<SongItem>() }
    if (songs.size == section.items.size && songs.size > 3) {
        val tracks = remember(songs) { songs.map { it.toTrack() } }
        SongShelf(
            title = section.title,
            songCount = tracks.size,
            onTitleClick = open,
            actions = actions.play?.let { play -> { PlayAll("section-play") { play(tracks, PlayerController.FROM_START) } } },
        ) { width ->
            items(tracks.size, key = { "$it-${tracks[it].id}" }) { index ->
                ShelfSong(tracks, index, width, "section-song")
            }
        }
    } else {
        Shelf(
            title = section.title,
            label = section.label,
            thumbnail =
                section.thumbnail?.let { url ->
                    { Cover(url, 44.dp, shape = CircleShape, placeholder = Res.drawable.artist) }
                },
            onTitleClick = open,
        ) {
            items(section.items.size, key = { "$it-${section.items[it].id}" }) { index ->
                YtItemCard(section.items[index], section.items)
            }
        }
    }
}

/** Grey shapes where the rows will be. */
@Composable
private fun LoadingRows() {
    ShimmerHost(Modifier.fillMaxWidth()) {
        repeat(2) {
            TextPlaceholder(Modifier.padding(horizontal = 16.dp, vertical = 12.dp).width(220.dp))
            Row(Modifier.padding(horizontal = 8.dp)) { repeat(6) { GridItemPlaceholder() } }
        }
        ListItemPlaceholder()
    }
}

/** What is pinned, as tiles that wrap to the width of the window. */
@Composable
private fun SpeedDial(items: List<SpeedDialItem>) {
    // A click on a song plays the pinned songs from there.
    val songs = remember(items) { items.filterIsInstance<SpeedDialItem.OfSong>().map { it.song.toTrack() } }
    Column(Modifier.fillMaxWidth().testTag("speed-dial")) {
        NavigationTitle(stringResource(Res.string.speed_dial))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 8.dp),
        ) {
            items.forEach { SpeedDialEntry(it, songs) }
        }
    }
}

@Composable
private fun SpeedDialEntry(
    item: SpeedDialItem,
    songs: List<Track>,
) {
    val actions = LocalPageActions.current
    when (item) {
        is SpeedDialItem.OfSong -> {
            val track = remember(item.song) { item.song.toTrack() }
            val play = {
                actions.play?.invoke(songs, songs.indexOfFirst { it.id == track.id })
                Unit
            }
            LocalItemMenu(item.song) {
                SpeedDialTile(track.title, track.artists, track.thumbnailUrl, Res.drawable.music_note, play, play)
            }
        }
        is SpeedDialItem.OfAlbum ->
            LibraryAlbumMenu(item.album) {
                val album = item.album
                SpeedDialTile(
                    album.title,
                    stringResource(Res.string.desktop_song_count, album.songCount),
                    album.thumbnailUrl,
                    Res.drawable.album,
                    onClick = { actions.open(Screen.LibraryAlbum(album.id, album.title)) },
                )
            }
        is SpeedDialItem.OfArtist ->
            LocalItemMenu(item.artist) {
                val artist = item.artist
                SpeedDialTile(
                    artist.artist.name,
                    stringResource(Res.string.desktop_song_count, artist.songCount),
                    artist.artist.thumbnailUrl,
                    Res.drawable.artist,
                    onClick = { actions.open(Screen.LibraryArtist(artist.id, artist.artist.name)) },
                    round = true,
                )
            }
        is SpeedDialItem.OfPlaylist ->
            LocalItemMenu(item.playlist) {
                val playlist = item.playlist
                SpeedDialTile(
                    playlist.playlist.name,
                    stringResource(Res.string.desktop_song_count, playlist.songCount),
                    playlist.thumbnails.firstOrNull(),
                    Res.drawable.queue_music,
                    onClick = { actions.open(Screen.Playlist(playlist.id, playlist.playlist.name)) },
                )
            }
    }
}

@Composable
private fun SpeedDialTile(
    title: String,
    detail: String,
    picture: String?,
    placeholder: DrawableResource,
    onClick: () -> Unit,
    onPlay: (() -> Unit)? = null,
    round: Boolean = false,
) {
    YdsGridItem(
        title = title,
        subtitle = detail,
        modifier = Modifier.testTag("speed-dial-tile"),
        thumbnailWidth = SpeedDialWidth,
        onClick = onClick,
        onPlay = onPlay,
    ) {
        Cover(
            picture,
            SpeedDialWidth,
            shape = if (round) CircleShape else coverShape(radius = 8.dp),
            placeholder = placeholder,
        )
    }
}

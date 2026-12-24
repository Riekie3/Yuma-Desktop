/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/moodandgenres/,
 * newrelease/, charts/ and browse/ @ 525b6cf.
 */
package app.yumadesktop.ui.online

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.data.db.entities.Artist
import app.yumadesktop.library.ContentFilter
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.toTrack
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.albums
import app.yumadesktop.resources.charts
import app.yumadesktop.resources.desktop_empty_page
import app.yumadesktop.resources.ep
import app.yumadesktop.resources.filter_all
import app.yumadesktop.resources.mood_and_genres
import app.yumadesktop.resources.music_note
import app.yumadesktop.resources.new_release
import app.yumadesktop.resources.new_releases
import app.yumadesktop.resources.singles
import app.yumadesktop.resources.top_music_videos
import app.yumadesktop.resources.trending_up
import app.yumadesktop.ui.home.PlayAll
import app.yumadesktop.ui.items.LocalOnline
import app.yumadesktop.ui.items.LocalPageActions
import app.yumadesktop.ui.items.OnlinePage
import app.yumadesktop.ui.items.PageButton
import app.yumadesktop.ui.items.PageButtons
import app.yumadesktop.ui.items.Shelf
import app.yumadesktop.ui.items.SongShelf
import app.yumadesktop.ui.items.YtItemCard
import app.yumadesktop.ui.items.pageFilter
import app.yumadesktop.ui.items.screen
import app.yumadesktop.ui.library.EmptyList
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.library.PlayButtons
import app.yumadesktop.ui.library.TrackRow
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.yds.NavigationTitle
import app.yumadesktop.ui.yds.YdsDimens
import re.muwmix.yuma.innertube.models.AlbumItem
import re.muwmix.yuma.innertube.models.AlbumReleaseType
import re.muwmix.yuma.innertube.models.SongItem
import re.muwmix.yuma.innertube.models.YTItem
import re.muwmix.yuma.innertube.pages.ChartsPage
import re.muwmix.yuma.innertube.pages.MoodAndGenres
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Moods and genres, with the ways to new releases and charts above them. */
@Composable
fun ExploreScreen() {
    val actions = LocalPageActions.current
    Column(Modifier.fillMaxSize()) {
        // Outside the page below, so they work while the moods load or fail.
        PageButtons(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp)) {
            PageButton(
                stringResource(Res.string.new_releases),
                Res.drawable.new_release,
                "explore-new-releases",
                onClick = { actions.open(Screen.NewReleases) },
                primary = true,
            )
            PageButton(
                stringResource(Res.string.charts),
                Res.drawable.trending_up,
                "explore-charts",
                onClick = { actions.open(Screen.Charts) },
                primary = true,
            )
        }
        OnlinePage("moods", { it.moods() }) { groups, _ -> Moods(groups) }
    }
}

@Composable
private fun Moods(groups: List<MoodAndGenres>) {
    val actions = LocalPageActions.current
    if (groups.all { it.items.isEmpty() }) {
        EmptyList(Res.drawable.music_note, stringResource(Res.string.desktop_empty_page))
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(200.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize().testTag("moods-grid"),
    ) {
        groups.forEachIndexed { group, moods ->
            item(key = "title-$group", span = { GridItemSpan(maxLineSpan) }) {
                NavigationTitle(title = moods.title.ifBlank { stringResource(Res.string.mood_and_genres) })
            }
            items(moods.items.size, key = { "$group-$it" }) { index ->
                val mood = moods.items[index]
                MoodButton(mood) { actions.open(mood.endpoint.screen(mood.title)) }
            }
        }
    }
}

/** A mood or genre with the colour YouTube Music gives it. */
@Composable
private fun MoodButton(
    mood: MoodAndGenres.Item,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .testTag("mood-button"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(6.dp).fillMaxHeight().background(Color(mood.stripeColor)))
        Text(
            mood.title,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}

private enum class ReleaseTab(
    val label: StringResource,
    val type: AlbumReleaseType?,
) {
    ALL(Res.string.filter_all, null),
    ALBUMS(Res.string.albums, AlbumReleaseType.ALBUM),
    SINGLES(Res.string.singles, AlbumReleaseType.SINGLE),
    EPS(Res.string.ep, AlbumReleaseType.EP),
}

/**
 * [albums] with those of the user's own artists first: followed ones, then the most played.
 * [artists] come most played first. Others keep YouTube Music's order.
 */
fun newReleasesInOrder(
    albums: List<AlbumItem>,
    artists: List<Artist>,
): List<AlbumItem> {
    val played = artists.withIndex().associate { it.value.id to it.index }
    val followed =
        artists
            .filter { it.artist.bookmarkedAt != null }
            .withIndex()
            .associate { it.value.id to it.index }
    return albums
        .distinctBy { it.id }
        .sortedBy { album ->
            val ids = album.artists.orEmpty().mapNotNull { it.id }
            ids.firstNotNullOfOrNull { followed[it] }
                ?: ids.firstNotNullOfOrNull { played[it] }?.plus(followed.size)
                ?: Int.MAX_VALUE
        }
}

@Composable
fun NewReleasesScreen() {
    OnlinePage("new-releases", { it.newReleases() }) { albums, _ -> NewReleases(albums) }
}

@Composable
private fun NewReleases(albums: List<AlbumItem>) {
    val library = LocalLibrary.current ?: return
    val filter = pageFilter() ?: return
    val artists by remember(library) { library.database.allArtistsByPlayTime() }.collectAsState(null)
    // The first answer is kept, so the grid does not jump around while songs play.
    val known = remember(library, artists != null) { artists } ?: return
    val shown = remember(albums, filter, known) { newReleasesInOrder(filter.apply(albums), known) }
    var tab by rememberSaveable { mutableStateOf(ReleaseTab.ALL) }
    if (shown.isEmpty()) {
        EmptyList(Res.drawable.music_note, stringResource(Res.string.desktop_empty_page))
        return
    }
    val tabs = ReleaseTab.entries.filter { it.type == null || shown.any { album -> album.releaseType == it.type } }
    val chosen = tab.takeIf { it in tabs } ?: ReleaseTab.ALL
    val items = if (chosen.type == null) shown else shown.filter { it.releaseType == chosen.type }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 24.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (choice in tabs) {
                FilterChip(
                    selected = choice == chosen,
                    onClick = { tab = choice },
                    label = { Text(stringResource(choice.label)) },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("release-tab-${choice.name.lowercase()}"),
                )
            }
        }
        CardGrid(items, "new-releases-grid")
    }
}

@Composable
private fun CardGrid(
    cards: List<YTItem>,
    testTag: String,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(YdsDimens.GridThumbnailHeight + 16.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        modifier = Modifier.fillMaxSize().testTag(testTag),
    ) {
        items(cards.size, key = { "$it-${cards[it].id}" }) { YtItemCard(cards[it], cards) }
    }
}

/** One titled row: songs as a block that plays, anything else as cards. */
data class ItemRow(
    val title: String,
    val items: List<YTItem>,
    /** Songs shown as cards: used for videos, whose pictures matter. */
    val asCards: Boolean = false,
)

@Composable
private fun ItemRowView(row: ItemRow) {
    val actions = LocalPageActions.current
    val songs = remember(row) { row.items.filterIsInstance<SongItem>() }
    if (!row.asCards && songs.size == row.items.size) {
        val tracks = remember(songs) { songs.map { it.toTrack() } }
        SongShelf(
            title = row.title,
            songCount = tracks.size,
            actions = actions.play?.let { play -> { PlayAll("row-play") { play(tracks, PlayerController.FROM_START) } } },
        ) { width ->
            items(tracks.size, key = { "$it-${tracks[it].id}" }) { index ->
                val track = tracks[index]
                Box(Modifier.width(width).height(60.dp), contentAlignment = Alignment.CenterStart) {
                    TrackRow(
                        track,
                        playing = track.id == actions.nowPlayingId,
                        onClick = actions.play?.let { play -> { play(tracks, index) } },
                        testTag = "row-song",
                    )
                }
            }
        }
    } else {
        Shelf(title = row.title) {
            items(row.items.size, key = { "$it-${row.items[it].id}" }) { YtItemCard(row.items[it], row.items) }
        }
    }
}

/** What YouTube Music calls the row of videos when it answers in English. */
private const val TOP_VIDEOS = "Top music videos"

/** The charts' rows without what is not wanted; the rows of videos show as cards, at the end. */
fun chartRows(
    page: ChartsPage,
    filter: ContentFilter,
    fallbackTitle: String,
): List<ItemRow> =
    page.sections
        .mapNotNull { section ->
            val items = filter.apply(section.items).distinctBy { it.id }
            if (items.isEmpty()) return@mapNotNull null
            ItemRow(section.title.ifBlank { fallbackTitle }, items, asCards = section.title == TOP_VIDEOS)
        }.sortedBy { if (it.asCards) 1 else 0 }

@Composable
fun ChartsScreen() {
    val online = LocalOnline.current ?: return
    OnlinePage("charts", { it.charts() }) { page, loader ->
        val filter = pageFilter() ?: return@OnlinePage
        val fallback = stringResource(Res.string.charts)
        val videos = stringResource(Res.string.top_music_videos)
        val rows =
            remember(page, filter, fallback, videos) {
                chartRows(page, filter, fallback).map { if (it.title == TOP_VIDEOS) it.copy(title = videos) else it }
            }
        val extending by loader.extending.collectAsState()
        if (rows.isEmpty()) {
            EmptyList(Res.drawable.trending_up, stringResource(Res.string.desktop_empty_page))
            return@OnlinePage
        }
        val list = rememberLazyListState()
        val atEnd by remember(list) {
            derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= list.layoutInfo.totalItemsCount - 1 }
        }
        LaunchedEffect(atEnd, page) {
            if (atEnd && page.continuation != null) {
                loader.extend { before ->
                    val next = before.continuation ?: return@extend before
                    val more = online.api.charts(next)
                    // A part that adds nothing ends the page.
                    ChartsPage(before.sections + more.sections, more.continuation.takeIf { more.sections.isNotEmpty() })
                }
            }
        }
        LazyColumn(
            state = list,
            contentPadding = PaddingValues(bottom = 24.dp),
            modifier = Modifier.fillMaxSize().testTag("charts-list"),
        ) {
            items(rows.size, key = { "$it-${rows[it].title}" }) { ItemRowView(rows[it]) }
            if (extending) {
                item(key = "more") {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            }
        }
    }
}

/** Any other page of YouTube Music: several rows, or one row spread over the whole page. */
@Composable
fun BrowseScreen(screen: Screen.Browse) {
    OnlinePage(screen.key, { it.browse(screen.browseId, screen.params) }) { result, _ ->
        val actions = LocalPageActions.current
        val filter = pageFilter() ?: return@OnlinePage
        val rows =
            remember(result, filter, screen.title) {
                result.items.mapNotNull { row ->
                    val items = filter.apply(row.items).distinctBy { it.id }
                    if (items.isEmpty()) null else ItemRow(row.title ?: screen.title, items)
                }
            }
        val only = rows.singleOrNull()
        when {
            rows.isEmpty() -> EmptyList(Res.drawable.music_note, stringResource(Res.string.desktop_empty_page))
            only == null ->
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier.fillMaxSize().testTag("browse-list"),
                ) {
                    items(rows.size, key = { "$it-${rows[it].title}" }) { ItemRowView(rows[it]) }
                }
            only.items.all { it is SongItem } -> {
                val tracks = remember(only) { only.items.filterIsInstance<SongItem>().map { it.toTrack() } }
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    modifier = Modifier.fillMaxSize().testTag("browse-songs"),
                ) {
                    item(key = "buttons") { PlayButtons(tracks, actions.play) }
                    items(tracks.size, key = { "$it-${tracks[it].id}" }) { index ->
                        val track = tracks[index]
                        TrackRow(
                            track,
                            playing = track.id == actions.nowPlayingId,
                            onClick = actions.play?.let { play -> { play(tracks, index) } },
                            testTag = "row-song",
                        )
                    }
                }
            }
            else -> CardGrid(only.items, "browse-grid")
        }
    }
}

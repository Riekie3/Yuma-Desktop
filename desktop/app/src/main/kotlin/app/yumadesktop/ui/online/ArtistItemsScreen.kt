/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/artist/ArtistItemsScreen.kt
 * and ArtistItemsViewModel.kt @ 525b6cf.
 */
package app.yumadesktop.ui.online

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.online.PageLoader
import app.yumadesktop.player.toTrack
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_empty_page
import app.yumadesktop.resources.music_note
import app.yumadesktop.ui.items.LocalOnline
import app.yumadesktop.ui.items.LocalPageActions
import app.yumadesktop.ui.items.OnlinePage
import app.yumadesktop.ui.items.YtItemCard
import app.yumadesktop.ui.items.pageFilter
import app.yumadesktop.ui.library.EmptyList
import app.yumadesktop.ui.library.PlayButtons
import app.yumadesktop.ui.library.TrackRow
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.yds.YdsDimens
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import org.jetbrains.compose.resources.stringResource

/** The items read so far, and where the next ones are. */
data class ItemList(
    val items: List<YTItem>,
    val continuation: String?,
)

@Composable
fun ArtistItemsScreen(screen: Screen.ArtistItems) {
    val online = LocalOnline.current ?: return
    OnlinePage(
        screen.key,
        { api ->
            val page = api.artistItems(BrowseEndpoint(screen.browseId, screen.params))
            ItemList(page.items.distinctBy { it.id }, page.continuation)
        },
    ) { list, loader ->
        ItemsPage(list, loader) { before ->
            val next = before.continuation ?: return@ItemsPage before
            val page = online.api.artistItemsMore(next)
            val items = (before.items + page.items).distinctBy { it.id }
            // A page that adds nothing ends the list, so it is not asked for again and again.
            ItemList(items, page.continuation.takeIf { items.size > before.items.size })
        }
    }
}

/** Songs show as a list with play buttons, anything else as a grid; more loads at the end. */
@Composable
fun ItemsPage(
    list: ItemList,
    loader: PageLoader<ItemList>,
    more: suspend (ItemList) -> ItemList,
) {
    val actions = LocalPageActions.current
    val filter = pageFilter() ?: return
    val items = remember(list, filter) { filter.apply(list.items) }
    val extending by loader.extending.collectAsState()

    fun loadMore() {
        if (list.continuation != null) loader.extend(more)
    }
    if (items.isEmpty()) {
        EmptyList(Res.drawable.music_note, stringResource(Res.string.desktop_empty_page))
        LaunchedEffect(list) { loadMore() }
        return
    }
    if (items.all { it is SongItem }) {
        val tracks = remember(items) { items.filterIsInstance<SongItem>().map { it.toTrack() } }
        val state = rememberLazyListState()
        val atEnd by remember(state) {
            derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= state.layoutInfo.totalItemsCount - 8 }
        }
        LaunchedEffect(atEnd, list) { if (atEnd) loadMore() }
        LazyColumn(
            state = state,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            modifier = Modifier.fillMaxSize().testTag("items-list"),
        ) {
            item(key = "buttons") { PlayButtons(tracks, actions.play) }
            items(tracks.size, key = { "$it-${tracks[it].id}" }) { index ->
                val track = tracks[index]
                TrackRow(
                    track,
                    playing = track.id == actions.nowPlayingId,
                    onClick = actions.play?.let { play -> { play(tracks, index) } },
                    testTag = "items-song",
                )
            }
            if (extending) item(key = "more") { Spinner() }
        }
    } else {
        val state = rememberLazyGridState()
        val atEnd by remember(state) {
            derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= state.layoutInfo.totalItemsCount - 8 }
        }
        LaunchedEffect(atEnd, list) { if (atEnd) loadMore() }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(YdsDimens.GridThumbnailHeight + 16.dp),
            state = state,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            modifier = Modifier.fillMaxSize().testTag("items-grid"),
        ) {
            items(items.size, key = { "$it-${items[it].id}" }) { YtItemCard(items[it], items) }
            if (extending) item(key = "more", span = { GridItemSpan(maxLineSpan) }) { Spinner() }
        }
    }
}

@Composable
private fun Spinner() {
    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp))
    }
}

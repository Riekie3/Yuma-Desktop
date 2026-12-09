/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.search

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.library.ContentFilter
import app.yumadesktop.player.Track
import app.yumadesktop.player.toTrack
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.arrow_top_left
import app.yumadesktop.resources.clear_search_history
import app.yumadesktop.resources.close
import app.yumadesktop.resources.clear
import app.yumadesktop.resources.desktop_edit_search
import app.yumadesktop.resources.desktop_remove
import app.yumadesktop.resources.desktop_search_error
import app.yumadesktop.resources.error
import app.yumadesktop.resources.filter_albums
import app.yumadesktop.resources.filter_artists
import app.yumadesktop.resources.filter_playlists
import app.yumadesktop.resources.filter_songs
import app.yumadesktop.resources.history
import app.yumadesktop.resources.no_results_found
import app.yumadesktop.resources.retry
import app.yumadesktop.ui.library.DownloadedShortcut
import app.yumadesktop.resources.search
import app.yumadesktop.resources.search_history
import app.yumadesktop.resources.search_off
import app.yumadesktop.resources.search_yt_music
import app.yumadesktop.ui.items.screen
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.shell.reportsTextFocus
import app.yumadesktop.ui.theme.LocalYumaColors
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** How close to the end of the list (in rows) the next page is requested. */
private const val LoadMoreDistance = 6

/**
 * @param nowPlayingId the song in the player, which is highlighted.
 * @param onPlay plays the songs of the results list, starting with the clicked one.
 * @param onOpen opens the page of an album, artist or playlist.
 */
@Composable
fun SearchScreen(
    controller: SearchController,
    nowPlayingId: String? = null,
    onPlay: ((List<Track>, Int) -> Unit)? = null,
    onOpen: ((Screen) -> Unit)? = null,
) {
    val state by controller.state.collectAsState()
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        SearchBox(controller, state)
        Spacer(Modifier.height(8.dp))
        if (state.showResults) {
            Results(controller, state, nowPlayingId, onPlay, onOpen)
        } else {
            Suggestions(controller, state)
        }
    }
}

@Composable
private fun SearchBox(
    controller: SearchController,
    state: SearchState,
) {
    // The text and cursor live here, so fast typing is never overwritten by an older state.
    var text by remember { mutableStateOf(TextFieldValue(state.input, TextRange(state.input.length))) }
    LaunchedEffect(state.inputRevision) {
        val latest = controller.state.value.input
        if (latest != text.text) text = TextFieldValue(latest, TextRange(latest.length))
    }

    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val focusPending by controller.focusPending.collectAsState()
    LaunchedEffect(Unit) {
        if (!controller.state.value.showResults) focus.requestFocus()
    }
    LaunchedEffect(focusPending) {
        if (focusPending) {
            focus.requestFocus()
            text = text.copy(selection = TextRange(0, text.text.length))
            controller.focusHandled()
        }
    }

    fun change(value: TextFieldValue) {
        val edited = value.text != text.text
        text = value
        if (edited) controller.onInput(value.text)
    }

    // After searching, the keys should control the player again.
    fun submit() {
        controller.submit(text.text)
        focusManager.clearFocus()
    }

    TextField(
        value = text,
        onValueChange = ::change,
        singleLine = true,
        shape = CircleShape,
        colors =
            TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
        placeholder = { Text(stringResource(Res.string.search_yt_music)) },
        leadingIcon = { RowIcon(Res.drawable.search) },
        trailingIcon = {
            if (text.text.isNotEmpty()) {
                IconButton(
                    onClick = {
                        change(TextFieldValue(""))
                        focus.requestFocus()
                    },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("search-clear"),
                ) {
                    RowIcon(Res.drawable.close, stringResource(Res.string.clear))
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit() }),
        modifier =
            Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .focusRequester(focus)
                .reportsTextFocus()
                .testTag("search-box")
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Enter, Key.NumPadEnter -> {
                            submit()
                            true
                        }
                        // Escape empties the box; on an empty box it leaves it.
                        Key.Escape -> {
                            if (text.text.isEmpty()) focusManager.clearFocus() else change(TextFieldValue(""))
                            true
                        }
                        else -> false
                    }
                },
    )
}

/** Recent searches while the box is empty, otherwise suggestions for what is typed. */
@Composable
private fun Suggestions(
    controller: SearchController,
    state: SearchState,
) {
    val recent by controller.recent.collectAsState()
    val showRecent = state.input.isBlank()

    LazyColumn(Modifier.widthIn(max = 640.dp).fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        if (showRecent && recent.isNotEmpty()) {
            item(key = "history-header") {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(Res.string.search_history),
                        style = MaterialTheme.typography.titleSmall,
                        color = LocalYumaColors.current.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = controller::clearHistory, modifier = Modifier.testTag("history-clear")) {
                        Text(stringResource(Res.string.clear_search_history))
                    }
                }
            }
            items(recent, key = { "history-$it" }) { entry ->
                TextRow(
                    text = entry,
                    icon = Res.drawable.history,
                    testTag = "history-row",
                    actionIcon = Res.drawable.close,
                    actionLabel = Res.string.desktop_remove,
                    onAction = { controller.removeFromHistory(entry) },
                    onClick = { controller.submit(entry) },
                )
            }
        } else if (!showRecent) {
            items(state.suggestions.distinct(), key = { "suggestion-$it" }) { suggestion ->
                TextRow(
                    text = suggestion,
                    icon = Res.drawable.search,
                    testTag = "suggestion-row",
                    actionIcon = Res.drawable.arrow_top_left,
                    actionLabel = Res.string.desktop_edit_search,
                    onAction = { controller.fill(suggestion) },
                    onClick = { controller.submit(suggestion) },
                )
            }
        }
    }
}

@Composable
private fun TextRow(
    text: String,
    icon: DrawableResource,
    testTag: String,
    actionIcon: DrawableResource,
    actionLabel: StringResource,
    onAction: () -> Unit,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(MaterialTheme.shapes.small)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .testTag(testTag)
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(icon)
        Spacer(Modifier.width(14.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onAction) { RowIcon(actionIcon, stringResource(actionLabel)) }
    }
}

@Composable
private fun RowIcon(
    icon: DrawableResource,
    description: String? = null,
) {
    Icon(
        painterResource(icon),
        contentDescription = description,
        tint = LocalYumaColors.current.textSecondary,
        modifier = Modifier.size(20.dp),
    )
}

@Composable
private fun Results(
    controller: SearchController,
    state: SearchState,
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
    onOpen: ((Screen) -> Unit)?,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (tab in SearchTab.entries) {
            FilterChip(
                selected = state.tab == tab,
                onClick = { controller.selectTab(tab) },
                label = { Text(stringResource(tab.label)) },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("tab-${tab.name.lowercase()}"),
            )
        }
    }
    Spacer(Modifier.height(8.dp))

    val tab = state.current
    val page = tab.page
    val filter = contentFilter()
    when {
        page == null && tab.failed -> Message(Res.drawable.error, Res.string.desktop_search_error, controller::retry)
        page == null || filter == null -> Loading()
        else -> {
            val shown = remember(page, filter) { filter.apply(page.items) }
            val barren = remember(state.query, state.tab, filter) { BarrenPages() }
            // Another page is worth asking for, unless the last few had nothing to show.
            val more = page.next.isNotEmpty() && barren.after(page, shown.size) < MaxBarrenPages
            when {
                shown.isNotEmpty() -> ResultList(controller, state, shown, more, nowPlayingId, onPlay, onOpen)
                tab.moreFailed -> Message(Res.drawable.error, Res.string.desktop_search_error, controller::retry)
                more -> {
                    LaunchedEffect(page) { controller.loadMore() }
                    Loading()
                }
                else -> Message(Res.drawable.search_off, Res.string.no_results_found)
            }
        }
    }
}

/** How many pages in a row may add nothing to the list (all hidden) before the app stops asking. */
private const val MaxBarrenPages = 4

private class BarrenPages {
    private var page: ResultPage? = null
    private var shown = 0
    private var count = 0

    /** The number of pages in a row, up to [latest], that showed nothing new. */
    fun after(
        latest: ResultPage,
        visible: Int,
    ): Int {
        if (latest !== page) {
            count = if (visible > shown) 0 else count + 1
            page = latest
            shown = visible
        }
        return count
    }
}

/** What to leave out of the results. Null while the saved choices are still being read. */
@Composable
private fun contentFilter(): ContentFilter? {
    val library = LocalLibrary.current ?: return remember { ContentFilter() }
    val filter by library.contentFilter.collectAsState()
    return filter
}

@Composable
private fun Loading() {
    Centered { CircularProgressIndicator(Modifier.testTag("search-loading")) }
}

private val SearchTab.label: StringResource
    get() =
        when (this) {
            SearchTab.SONGS -> Res.string.filter_songs
            SearchTab.ALBUMS -> Res.string.filter_albums
            SearchTab.ARTISTS -> Res.string.filter_artists
            SearchTab.PLAYLISTS -> Res.string.filter_playlists
        }

@Composable
private fun ResultList(
    controller: SearchController,
    state: SearchState,
    items: List<YTItem>,
    more: Boolean,
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
    onOpen: ((Screen) -> Unit)?,
) {
    val songs = remember(items) { items.filterIsInstance<SongItem>() }
    val focusManager = LocalFocusManager.current
    // One scroll position per search and tab, kept while the user visits other pages.
    val listState =
        rememberSaveable(state.query, state.tab, key = "results-${state.tab}-${state.query}", saver = LazyListState.Saver) {
            LazyListState()
        }
    LaunchedEffect(listState, items, more, state.current.page) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last -> if (more && last >= 0 && last >= items.size - LoadMoreDistance) controller.loadMore() }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(end = 12.dp).testTag("results-list"),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            items(items, key = { it.id }, contentType = { it::class }) { item ->
                val page = item.screen()
                val click: (() -> Unit)? =
                    if (item is SongItem && onPlay != null) {
                        {
                            focusManager.clearFocus()
                            onPlay(songs.map { it.toTrack() }, songs.indexOf(item))
                        }
                    } else if (page != null && onOpen != null) {
                        {
                            focusManager.clearFocus()
                            onOpen(page)
                        }
                    } else {
                        null
                    }
                ResultRow(item, click, playing = item.id == nowPlayingId)
            }
            if (state.current.loadingMore) {
                item(key = "loading-more") {
                    Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                    }
                }
            }
            if (state.current.moreFailed) {
                item(key = "more-failed") {
                    Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                        TextButton(onClick = controller::retry) { Text(stringResource(Res.string.retry)) }
                    }
                }
            }
        }
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(listState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
        )
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun Message(
    icon: DrawableResource,
    text: StringResource,
    onRetry: (() -> Unit)? = null,
) {
    Centered {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = LocalYumaColors.current.textSecondary,
                modifier = Modifier.size(48.dp),
            )
            Text(stringResource(text), color = LocalYumaColors.current.textSecondary)
            if (onRetry != null) {
                TextButton(onClick = onRetry, modifier = Modifier.testTag("search-retry")) {
                    Text(stringResource(Res.string.retry))
                }
                DownloadedShortcut()
            }
        }
    }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.items

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.arrow_back
import app.yumadesktop.resources.arrow_forward
import app.yumadesktop.resources.desktop_scroll_left
import app.yumadesktop.resources.desktop_scroll_right
import app.yumadesktop.ui.yds.LocalDisableAnimations
import app.yumadesktop.ui.yds.NavigationTitle
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The height of one song in a [SongShelf]. */
private val SongShelfRowHeight = 60.dp

/** The title of a row, with buttons to scroll it (a mouse wheel scrolls the page, not the row). */
@Composable
private fun ShelfHeader(
    title: String,
    state: ScrollableState,
    label: String?,
    subtitle: String?,
    thumbnail: (@Composable () -> Unit)?,
    onTitleClick: (() -> Unit)?,
    pagePx: () -> Float,
    actions: (@Composable () -> Unit)?,
) {
    val scope = rememberCoroutineScope()
    val still = LocalDisableAnimations.current

    fun page(direction: Int) {
        scope.launch {
            val distance = direction * pagePx()
            if (still) state.scrollBy(distance) else state.animateScrollBy(distance)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        NavigationTitle(
            title = title,
            label = label,
            subtitle = subtitle,
            thumbnail = thumbnail,
            onClick = onTitleClick,
            modifier = Modifier.weight(1f),
        )
        actions?.invoke()
        if (state.canScrollBackward || state.canScrollForward) {
            ScrollButton(Res.drawable.arrow_back, stringResource(Res.string.desktop_scroll_left), state.canScrollBackward, "shelf-left") {
                page(-1)
            }
            ScrollButton(Res.drawable.arrow_forward, stringResource(Res.string.desktop_scroll_right), state.canScrollForward, "shelf-right") {
                page(1)
            }
        }
        Spacer(Modifier.width(8.dp))
    }
}

@Composable
private fun ScrollButton(
    icon: DrawableResource,
    description: String,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(36.dp).pointerHoverIcon(PointerIcon.Hand).testTag(testTag),
    ) {
        Icon(painterResource(icon), description, Modifier.size(20.dp).graphicsLayer(alpha = if (enabled) 1f else 0.4f))
    }
}

/** A titled row of cards that scrolls sideways. */
@Composable
fun Shelf(
    title: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    subtitle: String? = null,
    thumbnail: (@Composable () -> Unit)? = null,
    onTitleClick: (() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    state: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth().testTag("shelf")) {
        ShelfHeader(
            title,
            state,
            label,
            subtitle,
            thumbnail,
            onTitleClick,
            // Nearly a whole screen of cards, so the last one seen stays in view.
            pagePx = { state.layoutInfo.viewportSize.width * 0.8f },
            actions,
        )
        LazyRow(
            state = state,
            contentPadding = PaddingValues(horizontal = 8.dp),
            modifier = Modifier.fillMaxWidth(),
            content = content,
        )
    }
}

/** A titled block of songs in columns of [rows], scrolling sideways. */
@Composable
fun SongShelf(
    title: String,
    songCount: Int,
    modifier: Modifier = Modifier,
    rows: Int = 4,
    onTitleClick: (() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    content: LazyGridScope.(columnWidth: Dp) -> Unit,
) {
    val state = rememberLazyGridState()
    val shownRows = songCount.coerceIn(1, rows)
    Column(modifier.fillMaxWidth().testTag("song-shelf")) {
        ShelfHeader(
            title,
            state,
            label = null,
            subtitle = null,
            thumbnail = null,
            onTitleClick,
            pagePx = { state.layoutInfo.viewportSize.width * 0.8f },
            actions,
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // As many columns as fit at 340 dp or more, with a peek at the next one.
            val columns = (maxWidth / 340.dp).toInt().coerceAtLeast(1)
            val columnWidth = if (songCount <= shownRows * columns) maxWidth / columns - 16.dp else maxWidth / columns - 40.dp
            LazyHorizontalGrid(
                rows = GridCells.Fixed(shownRows),
                state = state,
                contentPadding = PaddingValues(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().height(SongShelfRowHeight * shownRows),
            ) {
                content(columnWidth)
            }
        }
    }
}

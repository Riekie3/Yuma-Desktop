/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.queue

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.DefaultContextMenuRepresentation
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.QueueEntry
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.close
import app.yumadesktop.resources.desktop_close
import app.yumadesktop.resources.desktop_drag_to_reorder
import app.yumadesktop.resources.desktop_playing
import app.yumadesktop.resources.desktop_queue_empty
import app.yumadesktop.resources.drag_handle
import app.yumadesktop.resources.play
import app.yumadesktop.resources.play_next
import app.yumadesktop.resources.queue
import app.yumadesktop.resources.remove_from_queue
import app.yumadesktop.search.formatDuration
import app.yumadesktop.ui.images.SongArtwork
import app.yumadesktop.ui.theme.LocalYumaColors
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

val QueuePanelWidth = 340.dp

/** The queue beside the page: click to play, drag to reorder, right-click to move or remove. */
@Composable
fun QueuePanel(
    player: PlayerController,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier.testTag("queue-panel")) {
        Row(Modifier.width(QueuePanelWidth).fillMaxHeight()) {
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.weight(1f)) {
                Row(
                    Modifier.height(64.dp).padding(start = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(Res.string.queue),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onClose, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("queue-close")) {
                        Icon(
                            painterResource(Res.drawable.close),
                            contentDescription = stringResource(Res.string.desktop_close),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                QueueList(player)
            }
        }
    }
}

@Composable
private fun QueueList(player: PlayerController) {
    val songs by player.queue.state.collectAsState()
    if (songs.entries.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                stringResource(Res.string.desktop_queue_empty),
                color = LocalYumaColors.current.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
        return
    }

    // Opens at the playing song.
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = songs.currentIndex.coerceAtLeast(0))
    // Keeps the playing song in view when it changes, without moving the list otherwise.
    LaunchedEffect(songs.current?.key, songs.shuffled) {
        val index = player.queue.state.value.currentIndex
        val visible = listState.layoutInfo.visibleItemsInfo.any { it.index == index }
        if (index >= 0 && listState.layoutInfo.totalItemsCount > 0 && !visible) listState.animateScrollToItem(index)
    }
    val reorder =
        rememberReorderableLazyListState(listState) { from, to ->
            // By key, so a queue that changed meanwhile cannot move the wrong song.
            val entries = player.queue.state.value.entries
            player.queue.move(entries.indexOfFirst { it.key == from.key }, entries.indexOfFirst { it.key == to.key })
        }

    val colors = MaterialTheme.colorScheme
    val menuStyle =
        remember(colors) {
            DefaultContextMenuRepresentation(
                backgroundColor = colors.surfaceContainerHighest,
                textColor = colors.onSurface,
                itemHoverColor = colors.onSurface.copy(alpha = 0.1f),
            )
        }
    val playNextLabel = stringResource(Res.string.play_next)
    val removeLabel = stringResource(Res.string.remove_from_queue)

    CompositionLocalProvider(LocalContextMenuRepresentation provides menuStyle) {
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(end = 12.dp).testTag("queue-list"),
                contentPadding = PaddingValues(start = 8.dp, bottom = 16.dp),
            ) {
                items(songs.entries, key = { it.key }) { entry ->
                    val current = entry.key == songs.current?.key
                    ReorderableItem(reorder, key = entry.key) { dragging ->
                        ContextMenuArea(
                            items = {
                                buildList {
                                    if (!current) add(ContextMenuItem(playNextLabel) { player.queue.moveToNext(entry.key) })
                                    add(ContextMenuItem(removeLabel) { player.remove(entry.key) })
                                }
                            },
                        ) {
                            QueueRow(
                                entry = entry,
                                current = current,
                                dragging = dragging,
                                // The whole row can be dragged; a click without moving plays the song.
                                modifier = Modifier.draggableHandle(),
                                onClick = { player.select(entry.key) },
                            )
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
}

@Composable
private fun QueueRow(
    entry: QueueEntry,
    current: Boolean,
    dragging: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val secondary = LocalYumaColors.current.textSecondary
    val colors = MaterialTheme.colorScheme
    val background =
        when {
            dragging -> colors.surfaceContainerHighest
            current -> colors.primaryContainer.copy(alpha = 0.45f)
            hovered -> colors.onSurface.copy(alpha = 0.07f)
            else -> Color.Transparent
        }

    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .then(if (dragging) Modifier.shadow(6.dp, MaterialTheme.shapes.small) else Modifier)
            .clip(MaterialTheme.shapes.small)
            .background(background)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .then(modifier)
            .clickable(onClick = onClick)
            .semantics { selected = current }
            .testTag("queue-row")
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(Res.drawable.drag_handle),
            contentDescription = stringResource(Res.string.desktop_drag_to_reorder),
            tint = secondary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        SongArtwork(entry.track.thumbnailUrl, 40.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                entry.track.title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (current) colors.primary else Color.Unspecified,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                entry.track.artists,
                style = MaterialTheme.typography.bodySmall,
                color = secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (current) {
            Icon(
                painterResource(Res.drawable.play),
                contentDescription = stringResource(Res.string.desktop_playing),
                tint = colors.primary,
                modifier = Modifier.size(18.dp),
            )
        } else {
            entry.track.durationSeconds?.let {
                Text(formatDuration(it), style = MaterialTheme.typography.labelSmall, color = secondary)
            }
        }
    }
}

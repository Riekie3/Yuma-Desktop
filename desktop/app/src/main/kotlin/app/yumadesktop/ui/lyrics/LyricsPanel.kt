/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.lyrics

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.yumadesktop.lyrics.LocalLyrics
import app.yumadesktop.lyrics.LrcParser
import app.yumadesktop.lyrics.LyricsEntry
import app.yumadesktop.lyrics.LyricsTranslation
import app.yumadesktop.lyrics.SongLyrics
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_lyrics_follow
import app.yumadesktop.resources.lyrics_not_found
import app.yumadesktop.resources.refetch
import app.yumadesktop.resources.retry
import app.yumadesktop.resources.sync
import app.yumadesktop.resources.together_playback_empty
import app.yumadesktop.resources.translate
import app.yumadesktop.resources.translate_lyrics
import app.yumadesktop.resources.translation_failed
import app.yumadesktop.ui.shell.collectWhileSeen
import app.yumadesktop.ui.theme.LocalYumaColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** How long the words stay where the user scrolled them before they follow the song again. */
const val FollowAgainAfterMs = 5_000L

private const val InstrumentalMark = "• • •"

/**
 * The words of [track] (task 6.2). Timed words light up line by line and scroll along; a click on
 * a line jumps there. Scrolling by hand stops the following for [FollowAgainAfterMs].
 */
@Composable
fun LyricsPanel(
    player: PlayerController,
    track: Track?,
) {
    val controller = LocalLyrics.current
    if (track == null || controller == null) {
        Centred { Quiet(stringResource(if (track == null) Res.string.together_playback_empty else Res.string.lyrics_not_found)) }
        return
    }
    // Everything below starts afresh with each song.
    key(track.id) {
        val lyrics by remember(controller) { controller.lyrics(track) }.collectAsState()
        when (val shown = lyrics) {
            SongLyrics.Loading ->
                Centred { CircularProgressIndicator(Modifier.testTag("lyrics-loading")) }
            SongLyrics.NotFound ->
                Centred {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Quiet(stringResource(Res.string.lyrics_not_found), Modifier.testTag("lyrics-none"))
                        OutlinedButton(
                            onClick = { controller.searchAgain(track) },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("lyrics-retry"),
                        ) {
                            Text(stringResource(Res.string.retry))
                        }
                    }
                }
            is SongLyrics.Found -> {
                val latin by remember(shown) { controller.romanizations(shown) }.collectAsState(emptyMap())
                val translation by
                    remember(shown) { controller.translation(track, shown) }.collectAsState(LyricsTranslation.Off)
                val translated = (translation as? LyricsTranslation.Done)?.lines.orEmpty()
                Column(Modifier.fillMaxSize()) {
                    Lines(player, shown, latin, translated, Modifier.weight(1f))
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TranslationState(translation, Modifier.weight(1f))
                        val translating = translation != LyricsTranslation.Off
                        IconButton(
                            onClick = { controller.setTranslating(!translating) },
                            modifier =
                                Modifier
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .semantics { selected = translating }
                                    .testTag("lyrics-translate"),
                        ) {
                            Icon(
                                painterResource(Res.drawable.translate),
                                contentDescription = stringResource(Res.string.translate_lyrics),
                                tint = if (translating) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                            )
                        }
                        IconButton(
                            onClick = { controller.searchAgain(track) },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("lyrics-search-again"),
                        ) {
                            Icon(painterResource(Res.drawable.sync), contentDescription = stringResource(Res.string.refetch))
                        }
                    }
                }
            }
        }
    }
}

/** Says that a translation is on its way, or that it did not come. */
@Composable
private fun TranslationState(
    translation: LyricsTranslation,
    modifier: Modifier,
) {
    Box(modifier.padding(start = 8.dp)) {
        when (translation) {
            LyricsTranslation.Working ->
                CircularProgressIndicator(Modifier.size(18.dp).testTag("lyrics-translating"), strokeWidth = 2.dp)
            LyricsTranslation.Failed ->
                Quiet(stringResource(Res.string.translation_failed), Modifier.testTag("lyrics-translation-failed"))
            else -> Unit
        }
    }
}

/** The line being sung at [position], or -1 before the first one starts. */
internal fun currentLine(
    lines: List<LyricsEntry>,
    position: Long,
): Int {
    val index = LrcParser.findCurrentLineIndex(lines, position)
    // The parser answers 0 also while the first line has not started.
    return if (index == 0 && lines[0].time >= position + LineLeadMs) -1 else index
}

/** A line lights up this long before its time, as on Android. */
private const val LineLeadMs = 300L

@Composable
private fun Lines(
    player: PlayerController,
    lyrics: SongLyrics.Found,
    latin: Map<Int, String>,
    translated: Map<Int, String>,
    modifier: Modifier,
) {
    val lines = lyrics.lines
    // Only a change of line redraws the list, not every step of the position.
    val current by
        remember(player, lyrics) {
            if (lyrics.synced) player.positionMs.map { currentLine(lines, it) }.distinctUntilChanged() else flowOf(-1)
        }.collectWhileSeen(if (lyrics.synced) currentLine(lines, player.positionMs.value) else -1)
    val listState = rememberLazyListState()
    // Counts the user's own scrolling; 0 while the list follows the song.
    var userScrolls by remember { mutableIntStateOf(0) }
    val following = userScrolls == 0
    LaunchedEffect(userScrolls) {
        if (userScrolls > 0) {
            delay(FollowAgainAfterMs)
            userScrolls = 0
        }
    }
    LaunchedEffect(listState) {
        // Dragging with a finger; the mouse wheel and the scrollbar are watched below.
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) userScrolls++ }
    }
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(current, following) {
        if (!lyrics.synced || !following) return@LaunchedEffect
        val height = snapshotFlow { listState.layoutInfo.viewportSize.height }.first { it > 0 }
        // The line being sung sits a third of the way down.
        val line = current.coerceAtLeast(0)
        val offset = -(height / 3)
        if (placed) listState.animateScrollToItem(line, offset) else listState.scrollToItem(line, offset)
        placed = true
    }

    BoxWithConstraints(
        modifier.fillMaxWidth().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Scroll) userScrolls++
                }
            }
        },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(end = 12.dp).testTag("lyrics-list"),
            // Room below, so that the last lines can come up to where the others were.
            contentPadding = PaddingValues(top = 8.dp, bottom = if (lyrics.synced) maxHeight * 0.6f else 16.dp),
        ) {
            itemsIndexed(lines) { index, line ->
                Line(
                    line = line,
                    latin = latin[index],
                    translation = translated[index],
                    index = index,
                    synced = lyrics.synced,
                    current = index == current,
                    onClick = {
                        player.seekTo(line.time)
                        userScrolls = 0
                    },
                )
            }
        }
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(listState),
            modifier =
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().testTag("lyrics-scrollbar").pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) userScrolls++
                        }
                    }
                },
        )
        if (lyrics.synced && !following) {
            FilledTonalButton(
                onClick = { userScrolls = 0 },
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag("lyrics-follow"),
            ) {
                Text(stringResource(Res.string.desktop_lyrics_follow))
            }
        }
    }
}

@Composable
private fun Line(
    line: LyricsEntry,
    latin: String?,
    translation: String?,
    index: Int,
    synced: Boolean,
    current: Boolean,
    onClick: () -> Unit,
) {
    val bright = MaterialTheme.colorScheme.onSurface
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(MaterialTheme.shapes.small)
            .then(
                if (synced) {
                    Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onClick)
                        .semantics { selected = current }
                } else {
                    Modifier
                },
            ).padding(horizontal = 8.dp, vertical = if (synced) 8.dp else 3.dp)
            .testTag("lyrics-line-$index"),
    ) {
        Text(
            if (line.isInstrumental) InstrumentalMark else line.text,
            style = if (synced) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.bodyLarge,
            fontWeight = if (synced) FontWeight.Bold else null,
            color = if (!synced || current) bright else bright.copy(alpha = 0.4f),
        )
        if (latin != null) {
            Text(
                latin,
                style = if (synced) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                color = bright.copy(alpha = if (!synced || current) 0.75f else 0.35f),
                modifier = Modifier.testTag("lyrics-latin-$index"),
            )
        }
        if (translation != null) {
            Text(
                translation,
                style = if (synced) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary.copy(alpha = if (!synced || current) 1f else 0.5f),
                modifier = Modifier.testTag("lyrics-translation-$index"),
            )
        }
    }
}

@Composable
private fun Centred(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun Quiet(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = LocalYumaColors.current.textSecondary,
        textAlign = TextAlign.Center,
        modifier = modifier,
    )
}

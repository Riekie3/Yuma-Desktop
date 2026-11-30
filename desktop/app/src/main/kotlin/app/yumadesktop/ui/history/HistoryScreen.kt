/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.data.db.entities.EventWithSong
import app.yumadesktop.library.toTrack
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.clear_listen_history
import app.yumadesktop.resources.clear_listen_history_confirm
import app.yumadesktop.resources.desktop_history_empty
import app.yumadesktop.resources.history
import app.yumadesktop.resources.remove_from_history
import app.yumadesktop.resources.today
import app.yumadesktop.resources.yesterday
import app.yumadesktop.ui.library.ConfirmDialog
import app.yumadesktop.ui.library.EmptyList
import app.yumadesktop.ui.library.ListWithScrollbar
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.library.MenuAction
import app.yumadesktop.ui.library.TrackRow
import app.yumadesktop.ui.theme.LocalYumaColors
import org.jetbrains.compose.resources.stringResource
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val TimeOfDay = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
private val FullDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)

/** The songs listened to, newest first, one group per day. */
@Composable
fun HistoryScreen(
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
) {
    val library = LocalLibrary.current ?: return
    val events by remember(library) { library.history.events }.collectAsState(null)
    var confirmClear by remember { mutableStateOf(false) }
    val saved = events ?: return // still reading
    if (saved.isEmpty()) {
        EmptyList(Res.drawable.history, stringResource(Res.string.desktop_history_empty))
        return
    }

    val days = remember(saved) { saved.groupBy { it.event.timestamp.toLocalDate() } }
    // Playing from here queues the listed songs, each once, in the order shown.
    val tracks = remember(saved) { saved.map { it.song.toTrack() }.distinctBy { it.id } }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { confirmClear = true }, modifier = Modifier.testTag("history-clear-all")) {
                Text(stringResource(Res.string.clear_listen_history))
            }
        }
        val removeLabel = stringResource(Res.string.remove_from_history)
        ListWithScrollbar("history-list") {
            for ((day, plays) in days) {
                item(key = "day-$day", contentType = "day") { DayHeader(day) }
                items(plays, key = { it.event.id }, contentType = { "play" }) { play ->
                    HistoryRow(
                        play = play,
                        playing = play.song.id == nowPlayingId,
                        removeLabel = removeLabel,
                        onRemove = { library.history.remove(play.event.id) },
                        onClick =
                            onPlay?.let { start ->
                                { start(tracks, tracks.indexOfFirst { it.id == play.song.id }) }
                            },
                    )
                }
            }
        }
    }

    if (confirmClear) {
        ConfirmDialog(
            text = stringResource(Res.string.clear_listen_history_confirm),
            confirm = stringResource(Res.string.clear_listen_history),
            onConfirm = { library.history.clear() },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun DayHeader(day: LocalDate) {
    val today = LocalDate.now()
    Text(
        when (day) {
            today -> stringResource(Res.string.today)
            today.minusDays(1) -> stringResource(Res.string.yesterday)
            else -> FullDate.format(day)
        },
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp).testTag("history-day"),
    )
}

@Composable
private fun HistoryRow(
    play: EventWithSong,
    playing: Boolean,
    removeLabel: String,
    onRemove: () -> Unit,
    onClick: (() -> Unit)?,
) {
    val track = remember(play.song) { play.song.toTrack() }
    TrackRow(
        track = track,
        playing = playing,
        onClick = onClick,
        testTag = "history-play",
        menu = listOf(MenuAction(removeLabel, onRemove)),
    ) {
        Text(
            TimeOfDay.format(play.event.timestamp),
            style = MaterialTheme.typography.labelSmall,
            color = LocalYumaColors.current.textSecondary,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}

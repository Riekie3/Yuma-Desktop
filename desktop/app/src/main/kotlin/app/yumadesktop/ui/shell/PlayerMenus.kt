/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.SleepState
import app.yumadesktop.player.SleepTimer
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_minutes
import app.yumadesktop.resources.desktop_sleep_at_song_end
import app.yumadesktop.resources.desktop_sleep_in
import app.yumadesktop.resources.desktop_turn_off
import app.yumadesktop.resources.end_of_song
import app.yumadesktop.resources.ic_sleep_timer
import app.yumadesktop.resources.playback_speed_label
import app.yumadesktop.resources.sleep_timer
import app.yumadesktop.resources.speed
import app.yumadesktop.search.formatDuration
import app.yumadesktop.ui.theme.LocalYumaColors
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val SpeedChoices = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
private val SleepMinutes = listOf(15, 30, 45, 60)

/** 1.0 → "1×", 1.25 → "1.25×". */
internal fun speedLabel(speed: Float): String = speed.toString().removeSuffix(".0") + "×"

@Composable
internal fun SpeedButton(
    player: PlayerController,
    tagPrefix: String = "",
) {
    val speed by player.speed.collectAsState()
    var open by remember { mutableStateOf(false) }
    val title = stringResource(Res.string.playback_speed_label)
    Box {
        IconButton(
            onClick = { open = true },
            modifier = Modifier.size(36.dp).pointerHoverIcon(PointerIcon.Hand).testTag("${tagPrefix}speed"),
        ) {
            if (speed == 1f) {
                Icon(
                    painterResource(Res.drawable.speed),
                    contentDescription = title,
                    tint = LocalYumaColors.current.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                // A changed speed shows as a number, so it is not forgotten.
                Text(
                    speedLabel(speed),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.semantics { contentDescription = title },
                )
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MenuTitle(title)
            SpeedChoices.forEach { choice ->
                MenuChoice(speedLabel(choice), selected = choice == speed, testTag = "speed-$choice") {
                    open = false
                    player.setSpeed(choice)
                }
            }
        }
    }
}

@Composable
internal fun SleepButton(
    timer: SleepTimer,
    tagPrefix: String = "",
) {
    val state by timer.state.collectAsState()
    var open by remember { mutableStateOf(false) }
    val title = stringResource(Res.string.sleep_timer)
    Box {
        IconButton(
            onClick = { open = true },
            modifier = Modifier.size(36.dp).pointerHoverIcon(PointerIcon.Hand).testTag("${tagPrefix}sleep"),
        ) {
            Icon(
                painterResource(Res.drawable.ic_sleep_timer),
                contentDescription = title,
                tint =
                    if (state == SleepState.Off) {
                        LocalYumaColors.current.textSecondary
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                modifier = Modifier.size(20.dp),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MenuTitle(
                when (val now = state) {
                    SleepState.Off -> title
                    SleepState.EndOfSong -> stringResource(Res.string.desktop_sleep_at_song_end)
                    is SleepState.Counting ->
                        // Rounded up, so it starts at the full time and ends at 0:01.
                        stringResource(Res.string.desktop_sleep_in, formatDuration(((now.remainingMs + 999) / 1000).toInt()))
                },
            )
            SleepMinutes.forEach { minutes ->
                MenuChoice(stringResource(Res.string.desktop_minutes, minutes), testTag = "sleep-$minutes") {
                    open = false
                    timer.start(minutes)
                }
            }
            MenuChoice(
                stringResource(Res.string.end_of_song),
                selected = state == SleepState.EndOfSong,
                testTag = "sleep-end-of-song",
            ) {
                open = false
                timer.stopAtEndOfSong()
            }
            if (state != SleepState.Off) {
                MenuChoice(stringResource(Res.string.desktop_turn_off), testTag = "sleep-off") {
                    open = false
                    timer.cancel()
                }
            }
        }
    }
}

@Composable
private fun MenuTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = LocalYumaColors.current.textSecondary,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).testTag("menu-title"),
    )
}

@Composable
private fun MenuChoice(
    text: String,
    testTag: String,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Text(
                text,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            )
        },
        onClick = onClick,
        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag(testTag),
    )
}

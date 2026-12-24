/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yumadesktop.player.PlaybackProblem
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.QueueState
import app.yumadesktop.player.RepeatMode
import app.yumadesktop.player.SleepTimer
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_error_bot_check
import app.yumadesktop.resources.desktop_error_network
import app.yumadesktop.resources.desktop_error_no_stream
import app.yumadesktop.resources.desktop_error_player
import app.yumadesktop.resources.desktop_error_sign_in
import app.yumadesktop.resources.desktop_error_unavailable
import app.yumadesktop.resources.desktop_loading_song
import app.yumadesktop.resources.desktop_mute
import app.yumadesktop.resources.desktop_seek
import app.yumadesktop.resources.desktop_shuffle_on
import app.yumadesktop.resources.desktop_unmute
import app.yumadesktop.resources.expand_less
import app.yumadesktop.resources.next
import app.yumadesktop.resources.now_playing
import app.yumadesktop.resources.pause
import app.yumadesktop.resources.play
import app.yumadesktop.resources.queue
import app.yumadesktop.resources.queue_music
import app.yumadesktop.resources.repeat
import app.yumadesktop.resources.repeat_mode_all
import app.yumadesktop.resources.repeat_mode_off
import app.yumadesktop.resources.repeat_mode_one
import app.yumadesktop.resources.repeat_one
import app.yumadesktop.resources.shuffle
import app.yumadesktop.resources.skip_next
import app.yumadesktop.resources.skip_previous
import app.yumadesktop.resources.together_playback_empty
import app.yumadesktop.resources.volume
import app.yumadesktop.resources.volume_off
import app.yumadesktop.resources.volume_up
import app.yumadesktop.resources.widget_pause
import app.yumadesktop.resources.widget_previous
import app.yumadesktop.search.formatDuration
import app.yumadesktop.ui.images.SongArtwork
import app.yumadesktop.ui.library.DislikeButton
import app.yumadesktop.ui.library.DownloadButton
import app.yumadesktop.ui.library.LikeButton
import app.yumadesktop.ui.theme.LocalYumaColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** How often the time and seek bar move (finer updates would only cost CPU). */
private const val PositionStepMs = 250L

/** The bar along the bottom: what is playing, the controls, the seek bar and the volume. */
@Composable
fun NowPlayingBar(
    player: PlayerController?,
    modifier: Modifier = Modifier,
    queueOpen: Boolean = false,
    onToggleQueue: () -> Unit = {},
    sleepTimer: SleepTimer? = null,
    onOpenPlayer: () -> Unit = {},
) {
    Surface(
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier =
            modifier
                .fillMaxWidth()
                .padding(start = PanelGap, end = PanelGap, bottom = PanelGap)
                .panel()
                .testTag("now-playing-bar"),
    ) {
        Row(Modifier.height(84.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (player == null) {
                SongInfo(null, null, Modifier.weight(1f))
            } else {
                PlayerControls(player, queueOpen, onToggleQueue, sleepTimer, onOpenPlayer)
            }
        }
    }
}

@Composable
private fun RowScope.PlayerControls(
    player: PlayerController,
    queueOpen: Boolean,
    onToggleQueue: () -> Unit,
    sleepTimer: SleepTimer?,
    onOpenPlayer: () -> Unit,
) {
    val state by player.state.collectAsState()
    val songs by player.queue.state.collectAsState()
    val current = songs.current

    SongInfo(songs, state.problem, Modifier.weight(1f), onOpenPlayer)

    Box(Modifier.weight(1.6f).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 640.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            TransportRow(player)
            SeekRow(player, enabled = current != null && state.status != PlaybackStatus.LOADING)
        }
    }

    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
        SpeedButton(player)
        if (sleepTimer != null) SleepButton(sleepTimer)
        ToggleButton(
            icon = Res.drawable.queue_music,
            label = Res.string.queue,
            active = queueOpen,
            testTag = "queue-toggle",
            onClick = onToggleQueue,
        )
        ToggleButton(
            icon = Res.drawable.expand_less,
            label = Res.string.now_playing,
            active = false,
            testTag = "open-player",
            onClick = onOpenPlayer,
        )
        VolumeControl(player)
    }
}

/** Shuffle, previous, play, next and repeat; [large] for the full player. */
@Composable
internal fun TransportRow(
    player: PlayerController,
    large: Boolean = false,
    tagPrefix: String = "",
) {
    val state by player.state.collectAsState()
    val songs by player.queue.state.collectAsState()
    val current = songs.current
    val button = if (large) 48.dp else 36.dp

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (large) 12.dp else 4.dp)) {
        ToggleButton(
            icon = Res.drawable.shuffle,
            label = if (songs.shuffled) Res.string.desktop_shuffle_on else Res.string.shuffle,
            active = songs.shuffled,
            testTag = "${tagPrefix}shuffle",
            onClick = player.queue::toggleShuffle,
            size = button,
        )
        BarButton(Res.drawable.skip_previous, Res.string.widget_previous, "${tagPrefix}previous", current != null, button) {
            player.previous()
        }
        PlayButton(
            showsPause = state.showsPause,
            loading = state.status == PlaybackStatus.LOADING || state.status == PlaybackStatus.BUFFERING,
            enabled = current != null,
            onClick = { player.togglePlayPause() },
            size = if (large) 64.dp else 40.dp,
            tagPrefix = tagPrefix,
        )
        BarButton(Res.drawable.skip_next, Res.string.next, "${tagPrefix}next", songs.hasNext, button) { player.next() }
        ToggleButton(
            icon = if (songs.repeat == RepeatMode.ONE) Res.drawable.repeat_one else Res.drawable.repeat,
            label =
                when (songs.repeat) {
                    RepeatMode.OFF -> Res.string.repeat_mode_off
                    RepeatMode.ALL -> Res.string.repeat_mode_all
                    RepeatMode.ONE -> Res.string.repeat_mode_one
                },
            active = songs.repeat != RepeatMode.OFF,
            testTag = "${tagPrefix}repeat",
            onClick = player.queue::cycleRepeat,
            size = button,
        )
    }
}

@Composable
private fun SongInfo(
    songs: QueueState?,
    problem: PlaybackProblem?,
    modifier: Modifier,
    onOpenPlayer: () -> Unit = {},
) {
    val secondary = LocalYumaColors.current.textSecondary
    val track = songs?.current?.track
    // The cover and the names open the full player.
    val opens =
        if (track == null) {
            Modifier
        } else {
            Modifier.clip(MaterialTheme.shapes.small).pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onOpenPlayer)
        }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        SongArtwork(track?.thumbnailUrl, 56.dp, opens.testTag("bar-cover"))
        Spacer(Modifier.width(12.dp))
        if (track == null) {
            Text(
                stringResource(Res.string.together_playback_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = secondary,
                maxLines = 1,
            )
        } else {
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    // On the text itself: a clickable column would swallow the texts' own names.
                    modifier = opens.testTag("playing-title"),
                )
                if (problem == null) {
                    Text(
                        track.artists,
                        style = MaterialTheme.typography.bodySmall,
                        color = secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("playing-artist"),
                    )
                } else {
                    Text(
                        stringResource(problem.message),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("playback-error"),
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            LikeButton(track)
            DislikeButton(track)
            DownloadButton(track)
        }
    }
}

internal val PlaybackProblem.message: StringResource
    get() =
        when (this) {
            PlaybackProblem.BOT_CHECK -> Res.string.desktop_error_bot_check
            PlaybackProblem.SIGN_IN_REQUIRED -> Res.string.desktop_error_sign_in
            PlaybackProblem.UNAVAILABLE -> Res.string.desktop_error_unavailable
            PlaybackProblem.NETWORK -> Res.string.desktop_error_network
            PlaybackProblem.NO_STREAM -> Res.string.desktop_error_no_stream
            PlaybackProblem.PLAYER -> Res.string.desktop_error_player
        }

@Composable
private fun PlayButton(
    showsPause: Boolean,
    loading: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    size: Dp,
    tagPrefix: String,
) {
    val loadingLabel = stringResource(Res.string.desktop_loading_song)
    Box(Modifier.size(size + 8.dp), contentAlignment = Alignment.Center) {
        FilledIconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(size).pointerHoverIcon(PointerIcon.Hand).testTag("${tagPrefix}play-pause"),
        ) {
            Icon(
                painterResource(if (showsPause) Res.drawable.pause else Res.drawable.play),
                contentDescription = stringResource(if (showsPause) Res.string.widget_pause else Res.string.play),
                modifier = Modifier.size(size * 0.6f),
            )
        }
        if (loading) {
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                modifier =
                    Modifier.size(size + 8.dp).testTag("${tagPrefix}playback-loading").semantics { contentDescription = loadingLabel },
            )
        }
    }
}

@Composable
private fun BarButton(
    icon: DrawableResource,
    label: StringResource,
    testTag: String,
    enabled: Boolean,
    size: Dp,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(size).pointerHoverIcon(PointerIcon.Hand).testTag(testTag),
    ) {
        Icon(painterResource(icon), contentDescription = stringResource(label), modifier = Modifier.size(size * 2 / 3))
    }
}

/** A button that is lit while its setting is on. */
@Composable
private fun ToggleButton(
    icon: DrawableResource,
    label: StringResource,
    active: Boolean,
    testTag: String,
    onClick: () -> Unit,
    size: Dp = 36.dp,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(size).pointerHoverIcon(PointerIcon.Hand).testTag(testTag)) {
        Icon(
            painterResource(icon),
            contentDescription = stringResource(label),
            tint = if (active) MaterialTheme.colorScheme.primary else LocalYumaColors.current.textSecondary,
            modifier = Modifier.size(size * 0.55f),
        )
    }
}

@Composable
internal fun SeekRow(
    player: PlayerController,
    enabled: Boolean,
    tagPrefix: String = "",
) {
    val position by
        remember(player) { player.positionMs.map { it - it % PositionStepMs }.distinctUntilChanged() }
            .collectWhileSeen(0L)
    val duration by player.durationMs.collectAsState()
    // While the user drags, the bar follows the mouse; the song jumps when they let go.
    var drag by remember { mutableStateOf<Float?>(null) }
    val length = duration ?: 0L
    val fraction = drag ?: if (length > 0) (position.toFloat() / length).coerceIn(0f, 1f) else 0f
    val shown = drag?.let { (it * length).toLong() } ?: position

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TimeLabel(shown, "${tagPrefix}position", TextAlign.End)
        CompactSlider(
            value = fraction,
            enabled = enabled && length > 0,
            label = stringResource(Res.string.desktop_seek),
            onValueChange = { drag = it },
            onValueChangeFinished = {
                drag?.let { player.seekTo((it * length).toLong()) }
                drag = null
            },
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).testTag("${tagPrefix}seek-slider"),
        )
        TimeLabel(length, "${tagPrefix}duration", TextAlign.Start)
    }
}

@Composable
private fun TimeLabel(
    ms: Long,
    testTag: String,
    align: TextAlign,
) {
    Text(
        formatDuration((ms / 1000).toInt()),
        style = MaterialTheme.typography.labelSmall,
        color = LocalYumaColors.current.textSecondary,
        textAlign = align,
        maxLines = 1,
        modifier = Modifier.width(48.dp).testTag(testTag),
    )
}

@Composable
internal fun RowScope.VolumeControl(
    player: PlayerController,
    tagPrefix: String = "",
) {
    val volume by player.volume.collectAsState()
    val muted = volume <= 0f
    IconButton(
        onClick = { player.toggleMute() },
        modifier = Modifier.size(36.dp).pointerHoverIcon(PointerIcon.Hand).testTag("${tagPrefix}mute"),
    ) {
        Icon(
            painterResource(if (muted) Res.drawable.volume_off else Res.drawable.volume_up),
            contentDescription = stringResource(if (muted) Res.string.desktop_unmute else Res.string.desktop_mute),
            tint = LocalYumaColors.current.textSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
    CompactSlider(
        value = volume,
        enabled = true,
        label = stringResource(Res.string.volume),
        onValueChange = { player.setVolume(it) },
        // Shorter in a narrow window, so the buttons always fit.
        modifier = Modifier.weight(1f, fill = false).widthIn(max = 110.dp).testTag("${tagPrefix}volume-slider"),
    )
}

/** A thinner Material slider with a small round thumb, to fit the bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompactSlider(
    value: Float,
    enabled: Boolean,
    label: String,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val thumbColor =
        if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    Slider(
        value = value,
        enabled = enabled,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        thumb = { Box(Modifier.size(12.dp).clip(CircleShape).background(thumbColor)) },
        track = { sliderState ->
            SliderDefaults.Track(
                sliderState = sliderState,
                enabled = enabled,
                thumbTrackGapSize = 0.dp,
                trackInsideCornerSize = 0.dp,
                drawStopIndicator = null,
                modifier = Modifier.height(4.dp),
            )
        },
        modifier = modifier.height(20.dp).semantics { contentDescription = label },
    )
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.SleepTimer
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.close
import app.yumadesktop.resources.expand_more
import app.yumadesktop.resources.lyrics
import app.yumadesktop.resources.now_playing
import app.yumadesktop.resources.queue
import app.yumadesktop.resources.together_playback_empty
import app.yumadesktop.settings.KaraokeStripKey
import app.yumadesktop.ui.items.albumScreen
import app.yumadesktop.ui.items.screen
import app.yumadesktop.ui.library.DislikeButton
import app.yumadesktop.ui.library.DownloadButton
import app.yumadesktop.ui.library.LikeButton
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.lyrics.KaraokeStrip
import app.yumadesktop.ui.lyrics.LyricsPanel
import app.yumadesktop.ui.queue.QueueList
import app.yumadesktop.ui.settings.savedValue
import app.yumadesktop.ui.shell.PlayerPane
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.shell.SeekRow
import app.yumadesktop.ui.shell.ShellState
import app.yumadesktop.ui.shell.SleepButton
import app.yumadesktop.ui.shell.SpeedButton
import app.yumadesktop.ui.shell.TransportRow
import app.yumadesktop.ui.shell.VolumeControl
import app.yumadesktop.ui.shell.WindowButtons
import app.yumadesktop.ui.shell.message
import app.yumadesktop.ui.shell.windowDrag
import app.yumadesktop.ui.theme.LocalYumaColors
import app.yumadesktop.ui.yds.Cover
import app.yumadesktop.ui.yds.coverShape
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** From this window width the lyrics and the queue sit side by side; below it they take turns. */
val PlayerPanesSideBySideFrom = 1200.dp

private val LargestCover = 520.dp
private val PanelShape = RoundedCornerShape(18.dp)

/**
 * The player over the whole window, opened from the now-playing bar: the cover and the controls
 * on the left, the lyrics and the queue next to them. Esc or the arrow at the top closes it.
 * [onOpen] opens a page (an artist or the album); the player closes for it.
 */
@Composable
fun FullPlayer(
    player: PlayerController,
    shell: ShellState,
    sleepTimer: SleepTimer?,
    onOpen: (Screen) -> Unit,
    modifier: Modifier = Modifier,
) {
    val songs by player.queue.state.collectAsState()
    val track = songs.current?.track
    val focusManager = LocalFocusManager.current
    val open = { screen: Screen ->
        shell.closePlayer()
        onOpen(screen)
    }

    // Takes every click, so nothing reaches the page underneath.
    Box(modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { focusManager.clearFocus() } }.testTag("full-player")) {
        PlayerBackdrop(track?.thumbnailUrl)
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val sideBySide = maxWidth >= PlayerPanesSideBySideFrom
                SideEffect { shell.playerPanesSideBySide = sideBySide }
                Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
                    Header(onClose = shell::closePlayer)
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        // Beside the lyrics panel a strip would say the same twice.
                        val strip = !sideBySide && shell.playerPane != PlayerPane.LYRICS
                        MainColumn(player, track, sleepTimer, open, strip, Modifier.weight(if (sideBySide) 1.2f else 1f).fillMaxHeight())
                        if (sideBySide) {
                            Panel(Res.string.lyrics, "player-lyrics", Modifier.weight(1f)) { LyricsPanel(player, track) }
                            Panel(Res.string.queue, "player-queue", Modifier.weight(1f)) { QueueList(player) }
                        } else {
                            Column(Modifier.weight(1.1f).fillMaxHeight()) {
                                PaneChips(shell)
                                if (shell.playerPane == PlayerPane.LYRICS) {
                                    Panel(null, "player-lyrics", Modifier.fillMaxWidth()) { LyricsPanel(player, track) }
                                } else {
                                    Panel(null, "player-queue", Modifier.fillMaxWidth()) { QueueList(player) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().windowDrag().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("player-close")) {
            Icon(painterResource(Res.drawable.expand_more), contentDescription = stringResource(Res.string.close))
        }
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(Res.string.now_playing),
            style = MaterialTheme.typography.titleMedium,
            color = LocalYumaColors.current.textSecondary,
        )
        Spacer(Modifier.weight(1f))
        WindowButtons()
    }
}

/** The big cover with the song's name and the controls under it. */
@Composable
private fun MainColumn(
    player: PlayerController,
    track: Track?,
    sleepTimer: SleepTimer?,
    onOpen: (Screen) -> Unit,
    karaokeStrip: Boolean,
    modifier: Modifier,
) {
    val state by player.state.collectAsState()
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        // The cover takes what height the controls leave.
        BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val side = min(min(maxWidth, maxHeight), LargestCover)
            Cover(track?.thumbnailUrl, side, Modifier.testTag("full-cover"), shape = coverShape(radius = 18.dp))
        }
        Spacer(Modifier.height(20.dp))
        val settings = LocalLibrary.current?.settings
        val stripOn = settings?.savedValue(KaraokeStripKey, true) != false
        if (karaokeStrip && stripOn) KaraokeStrip(player, track, Modifier.widthIn(max = 560.dp))
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (track == null) {
                Text(stringResource(Res.string.together_playback_empty), style = MaterialTheme.typography.titleLarge)
            } else {
                SongNames(track, onOpen)
            }
            state.problem?.let {
                Text(
                    stringResource(it.message),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp).testTag("full-error"),
                )
            }
            Spacer(Modifier.height(8.dp))
            SeekRow(player, enabled = track != null && state.status != PlaybackStatus.LOADING, tagPrefix = "full-")
            Spacer(Modifier.height(4.dp))
            TransportRow(player, large = true, tagPrefix = "full-")
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                SpeedButton(player, tagPrefix = "full-")
                if (sleepTimer != null) SleepButton(sleepTimer, tagPrefix = "full-")
                Spacer(Modifier.width(16.dp))
                VolumeControl(player, tagPrefix = "full-")
            }
        }
    }
}

/** The title with the like button, then the artists and the album, each leading to its page. */
@Composable
private fun SongNames(
    track: Track,
    onOpen: (Screen) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("full-title"),
            )
            Row {
                if (track.artistList.isEmpty()) {
                    LinkText(track.artists, null)
                } else {
                    track.artistList.forEachIndexed { index, artist ->
                        val page = artist.screen()
                        LinkText(
                            if (index < track.artistList.lastIndex) "${artist.name}, " else artist.name,
                            page?.let { { onOpen(it) } },
                            Modifier.weight(1f, fill = false).testTag("full-artist"),
                        )
                    }
                }
            }
            val album = track.albumScreen()
            if (album != null && !track.albumName.isNullOrBlank()) {
                LinkText(track.albumName, { onOpen(album) }, Modifier.testTag("full-album"))
            }
        }
        DownloadButton(track)
        LikeButton(track, modifier = Modifier.testTag("full-like"))
        DislikeButton(track, modifier = Modifier.testTag("full-dislike"))
    }
}

@Composable
private fun LinkText(
    text: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = LocalYumaColors.current.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            if (onClick == null) {
                modifier
            } else {
                modifier.clip(MaterialTheme.shapes.extraSmall).pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onClick)
            },
    )
}

@Composable
private fun PaneChips(shell: ShellState) {
    Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(PlayerPane.LYRICS to Res.string.lyrics, PlayerPane.QUEUE to Res.string.queue).forEach { (pane, label) ->
            FilterChip(
                selected = shell.playerPane == pane,
                onClick = { shell.playerPane = pane },
                label = { Text(stringResource(label)) },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("player-tab-${pane.name.lowercase()}"),
            )
        }
    }
}

/** A see-through card over the backdrop. */
@Composable
private fun Panel(
    title: StringResource?,
    testTag: String,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxHeight()
            .clip(PanelShape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.45f))
            .testTag(testTag),
    ) {
        if (title != null) {
            Text(
                stringResource(title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            )
        } else {
            Spacer(Modifier.height(8.dp))
        }
        content()
    }
}

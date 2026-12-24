/*
 * Yuma Desktop (2026) | Idea from the Android app's inline karaoke strip (YumaPlayer 1.2.0-RC.4),
 * written fresh for the desktop.
 * GPL-3.0 License
 */

package app.yumadesktop.ui.lyrics

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.yumadesktop.lyrics.KaraokeView
import app.yumadesktop.lyrics.LocalLyrics
import app.yumadesktop.lyrics.LyricsController
import app.yumadesktop.lyrics.SongLyrics
import app.yumadesktop.lyrics.karaokeView
import app.yumadesktop.player.Track
import app.yumadesktop.player.PlayerController
import app.yumadesktop.ui.shell.collectWhileSeen
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Two lines of the lyrics above the song's name: the line being sung with its words lighting up,
 * and the next one dimmed. Shows nothing for songs without time-synced lyrics.
 */
@Composable
fun KaraokeStrip(
    player: PlayerController,
    track: Track?,
    modifier: Modifier = Modifier,
) {
    val controller = LocalLyrics.current
    if (controller == null || track == null) return
    // Each song starts afresh.
    key(track.id) { Synced(controller, player, track, modifier) }
}

@Composable
private fun Synced(
    controller: LyricsController,
    player: PlayerController,
    track: Track,
    modifier: Modifier,
) {
    val lyrics by remember(controller) { controller.lyrics(track) }.collectAsState()
    val found = lyrics as? SongLyrics.Found
    if (found != null && found.synced) {
        // Redraws on a new word or line only, not at every step of the position.
        val view by
            remember(found) {
                player.positionMs.map { karaokeView(found.lines, it) }.distinctUntilChanged()
            }.collectWhileSeen(karaokeView(found.lines, player.positionMs.value))
        view?.let { Strip(it, modifier) }
    }
}

@Composable
private fun Strip(
    view: KaraokeView,
    modifier: Modifier,
) {
    val bright = MaterialTheme.colorScheme.onSurface
    Column(
        modifier.fillMaxWidth().heightIn(min = 64.dp).padding(bottom = 12.dp).testTag("karaoke-strip"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            buildAnnotatedString {
                for (word in view.current) {
                    withStyle(SpanStyle(color = bright.copy(alpha = if (word.lit) 1f else 0.4f))) { append(word.text) }
                }
            },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("karaoke-current"),
        )
        view.next?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = bright.copy(alpha = 0.4f),
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("karaoke-next"),
            )
        }
    }
}

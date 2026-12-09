/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_explicit
import app.yumadesktop.resources.explicit
import app.yumadesktop.search.formatDuration
import app.yumadesktop.ui.images.SongArtwork
import app.yumadesktop.ui.theme.LocalYumaColors
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * A saved song in a list (history, library, playlist): cover, title, artists, heart and length,
 * with a right-click menu. [leading] comes before the cover (a drag handle), [trailing] before
 * the heart. [artwork] off leaves out the cover (an album page shows track numbers).
 */
@Composable
fun TrackRow(
    track: Track,
    playing: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    testTag: String = "track-row",
    menu: List<MenuAction> = emptyList(),
    background: Color = Color.Transparent,
    artwork: Boolean = true,
    leading: (@Composable RowScope.() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val secondary = LocalYumaColors.current.textSecondary

    SongMenu(track, menu) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .clip(MaterialTheme.shapes.small)
                .background(if (hovered) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f) else background)
                .hoverable(interaction)
                .then(modifier)
                .then(
                    if (onClick == null) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onClick),
                ).testTag(testTag)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke(this)
            if (artwork) {
                SongArtwork(track.thumbnailUrl, 40.dp)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (playing) MaterialTheme.colorScheme.primary else Color.Unspecified,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (track.explicit) {
                        Icon(
                            painterResource(Res.drawable.explicit),
                            contentDescription = stringResource(Res.string.desktop_explicit),
                            tint = secondary,
                            modifier = Modifier.padding(end = 4.dp).size(16.dp),
                        )
                    }
                    Text(
                        listOfNotNull(track.artists, track.albumName).filter { it.isNotBlank() }.joinToString(" • "),
                        style = MaterialTheme.typography.bodySmall,
                        color = secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            trailing?.invoke(this)
            Spacer(Modifier.width(8.dp))
            DownloadBadge(track.id)
            LikeButton(track, offer = hovered)
            Text(
                track.durationSeconds?.let(::formatDuration).orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = secondary,
                maxLines = 1,
                modifier = Modifier.width(44.dp).padding(start = 8.dp),
            )
        }
    }
}

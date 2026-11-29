/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.images

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.music_note
import app.yumadesktop.ui.theme.LocalYumaColors
import coil3.compose.AsyncImage
import org.jetbrains.compose.resources.painterResource

/** A song's cover, with a note icon underneath that shows while loading or when there is none. */
@Composable
fun SongArtwork(
    url: String?,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.size(size).clip(MaterialTheme.shapes.extraSmall).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(Res.drawable.music_note), null, tint = LocalYumaColors.current.textSecondary, modifier = Modifier.size(22.dp))
        if (!url.isNullOrBlank()) {
            AsyncImage(
                // Twice the size on screen, so covers stay sharp on high-resolution displays.
                model = remember(url, size) { resizeThumbnail(url, (size.value * 2).toInt()) },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

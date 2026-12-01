/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.images

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import app.yumadesktop.ui.yds.Cover

/** A song's cover in a list, with a note icon underneath that shows while loading or when there is none. */
@Composable
fun SongArtwork(
    url: String?,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Cover(url, size, modifier, shape = MaterialTheme.shapes.extraSmall)
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.yds

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.music_note
import app.yumadesktop.ui.images.resizeThumbnail
import app.yumadesktop.ui.theme.LocalYumaColors
import coil3.compose.AsyncImage
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** Covers are square with rounded corners; artists are round. */
@Composable
fun coverShape(
    circle: Boolean = false,
    radius: Dp = YdsDimens.ThumbnailCornerRadius,
): Shape = if (circle) CircleShape else remember(radius) { RoundedCornerShape(radius) }

/**
 * A cover [size] wide and high: the picture at [url] with the thin YDS edge, over a
 * [placeholder] icon that shows while loading or when there is no picture.
 */
@Composable
fun Cover(
    url: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    shape: Shape = coverShape(),
    placeholder: DrawableResource = Res.drawable.music_note,
) {
    Box(
        modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest).coverBorder(shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(placeholder),
            null,
            tint = LocalYumaColors.current.textSecondary,
            modifier = Modifier.size(if (size < 96.dp) 22.dp else size / 3),
        )
        if (!url.isNullOrBlank()) {
            AsyncImage(
                // Twice the size on screen, so covers stay sharp on high-resolution displays.
                model = remember(url, size) { resizeThumbnail(url, (size.value * 2).toInt()) },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(shape).coverBorder(shape),
            )
        }
    }
}

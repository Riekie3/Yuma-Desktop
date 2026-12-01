/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from designsystem/src/main/kotlin/moe/rukamori/archivetune/ui/component/items/BaseLayoutItems.kt
 * @ 525b6cf. Desktop: items react to hovering, and a grid item shows its play button on hover.
 */
package app.yumadesktop.ui.yds

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.play
import app.yumadesktop.ui.theme.LocalYumaColors
import org.jetbrains.compose.resources.painterResource

private val ItemCorner = 12.dp
private const val ACTIVE_ALPHA = 0.2f

/**
 * A row: picture, title and subtitle, then [trailing]. [active] marks the song that is playing.
 * The title scrolls while the mouse is over the row.
 */
@Composable
fun YdsListItem(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    badges: (@Composable RowScope.() -> Unit)? = null,
    active: Boolean = false,
    onClick: (() -> Unit)? = null,
    leading: @Composable () -> Unit = {},
    thumbnail: @Composable () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val colors = LocalYumaColors.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val fill =
        when {
            active -> colors.glassBorder.copy(alpha = ACTIVE_ALPHA)
            hovered -> colors.rippleColor.copy(alpha = colors.rippleColor.alpha / 2)
            else -> Color.Transparent
        }
    Row(
        modifier
            .height(YdsDimens.ListItemHeight)
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(ItemCorner))
            .background(fill)
            .hoverable(source)
            .then(if (onClick == null) Modifier else Modifier.yumaClickable(pressedScale = 0.99f, onClick = onClick))
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        thumbnail()
        Column(
            Modifier.weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            MarqueeText(
                title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = if (active) MaterialTheme.colorScheme.primary else colors.textPrimary,
                scrolling = hovered,
            )
            if (subtitle != null || badges != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    CompositionLocalProvider(LocalContentColor provides colors.textSecondary) { badges?.invoke(this) }
                    if (subtitle != null) {
                        MarqueeText(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            scrolling = hovered,
                        )
                    }
                }
            }
        }
        CompositionLocalProvider(LocalContentColor provides colors.textSecondary) { trailing() }
    }
}

/**
 * A card: a picture of [thumbnailWidth] x [thumbnailHeight] with the title and subtitle below.
 * When [onPlay] is given, hovering shows a play button on the picture.
 */
@Composable
fun YdsGridItem(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    badges: (@Composable RowScope.() -> Unit)? = null,
    thumbnailWidth: Dp = YdsDimens.GridThumbnailHeight,
    onClick: () -> Unit = {},
    onPlay: (() -> Unit)? = null,
    thumbnail: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalYumaColors.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Column(
        modifier
            .width(thumbnailWidth + 16.dp)
            .clip(RoundedCornerShape(ItemCorner))
            .background(if (hovered) colors.rippleColor.copy(alpha = colors.rippleColor.alpha / 2) else Color.Transparent)
            .hoverable(source)
            .yumaClickable(pressedScale = 0.98f, onClick = onClick)
            .padding(8.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            thumbnail()
            if (hovered && onPlay != null) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .yumaClickable(onClick = onPlay)
                        .testTag("grid-play"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(Res.drawable.play), null, tint = MaterialTheme.colorScheme.onPrimary)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        MarqueeText(
            title,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
            color = colors.textPrimary,
            scrolling = hovered,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            CompositionLocalProvider(LocalContentColor provides colors.textSecondary) { badges?.invoke(this) }
            if (!subtitle.isNullOrEmpty()) {
                MarqueeText(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, scrolling = hovered)
            }
        }
    }
}

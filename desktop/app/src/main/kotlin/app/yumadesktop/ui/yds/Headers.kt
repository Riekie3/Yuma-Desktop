/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from designsystem/src/main/kotlin/moe/rukamori/archivetune/ui/component/NavigationTitle.kt
 * and ChipsRow.kt @ 525b6cf.
 */
package app.yumadesktop.ui.yds

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.arrow_forward
import app.yumadesktop.resources.check
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** A section heading, with a small [label] above, and an arrow when it opens a page. */
@Composable
fun NavigationTitle(
    title: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    subtitle: String? = null,
    thumbnail: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onClick == null) Modifier else Modifier.yumaClickable(pressedScale = 0.99f, onClick = onClick))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        thumbnail?.invoke()
        Column(Modifier.weight(1f)) {
            if (label != null) {
                Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onClick != null) {
            Icon(painterResource(Res.drawable.arrow_forward), null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

/** One row of filter chips that scrolls sideways; the chosen one gets a tick. */
@Composable
fun <E> ChipsRow(
    chips: List<Pair<E, String>>,
    selected: E?,
    onSelect: (E) -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "chips",
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    icons: Map<E, DrawableResource> = emptyMap(),
) {
    val scroll = rememberScrollState()
    Row(
        modifier
            .fillMaxWidth()
            .testTag(testTag)
            .horizontalFadingEdge(scroll)
            .horizontalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        chips.forEachIndexed { index, (value, label) ->
            val chosen = selected == value
            val icon = icons[value]
            FilterChip(
                selected = chosen,
                onClick = { onSelect(value) },
                label = { Text(label) },
                leadingIcon =
                    if (!chosen && icon == null) {
                        null
                    } else {
                        {
                            Icon(
                                painterResource(if (chosen) Res.drawable.check else icon!!),
                                null,
                                modifier = Modifier.size(FilterChipDefaults.IconSize),
                            )
                        }
                    },
                shape = RoundedCornerShape(20.dp),
                border = null,
                colors = FilterChipDefaults.filterChipColors(containerColor = containerColor),
                modifier = Modifier.height(36.dp).pointerHoverIcon(PointerIcon.Hand).testTag("$testTag-$index"),
            )
        }
    }
}

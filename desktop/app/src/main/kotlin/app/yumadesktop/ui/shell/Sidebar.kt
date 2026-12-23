/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_news
import app.yumadesktop.resources.desktop_no_pinned_playlists
import app.yumadesktop.resources.desktop_pinned_playlists
import app.yumadesktop.resources.explore
import app.yumadesktop.resources.filter_library
import app.yumadesktop.resources.history
import app.yumadesktop.resources.home
import app.yumadesktop.resources.ic_home
import app.yumadesktop.resources.ic_home_outline
import app.yumadesktop.resources.ic_library
import app.yumadesktop.resources.ic_library_outline
import app.yumadesktop.resources.ic_search
import app.yumadesktop.resources.ic_settings
import app.yumadesktop.resources.ic_settings_outline
import app.yumadesktop.resources.newspaper
import app.yumadesktop.resources.queue_music
import app.yumadesktop.resources.search
import app.yumadesktop.resources.settings
import app.yumadesktop.resources.shortcut_explore
import app.yumadesktop.resources.stats
import app.yumadesktop.resources.trending_up
import app.yumadesktop.resources.yuma_app_icon
import app.yumadesktop.ui.news.LocalNews
import app.yumadesktop.ui.theme.LocalYumaColors
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

val SidebarWidth = 232.dp
val SidebarCollapsedWidth = 72.dp

@Composable
fun Sidebar(
    collapsed: Boolean,
    current: Screen,
    pinned: List<Screen.Playlist>,
    onSelect: (Screen) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier =
            modifier
                .width(if (collapsed) SidebarCollapsedWidth else SidebarWidth)
                .fillMaxHeight()
                .panel()
                .testTag(if (collapsed) "sidebar-collapsed" else "sidebar-expanded"),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (LocalWindowFrame.current != null) {
                Row(Modifier.fillMaxWidth().windowDrag().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    WindowButtons(compact = collapsed)
                }
            }
            Brand(collapsed)
            SidebarItem(
                label = stringResource(Res.string.home),
                icon = if (current == Screen.Home) Res.drawable.ic_home else Res.drawable.ic_home_outline,
                selected = current == Screen.Home,
                collapsed = collapsed,
                testTag = "nav-home",
                onClick = { onSelect(Screen.Home) },
            )
            SidebarItem(
                label = stringResource(Res.string.search),
                icon = Res.drawable.ic_search,
                selected = current == Screen.Search,
                collapsed = collapsed,
                testTag = "nav-search",
                onClick = { onSelect(Screen.Search) },
            )
            SidebarItem(
                label = stringResource(Res.string.explore),
                icon = Res.drawable.shortcut_explore,
                selected = current == Screen.Explore,
                collapsed = collapsed,
                testTag = "nav-explore",
                onClick = { onSelect(Screen.Explore) },
            )
            SidebarItem(
                label = stringResource(Res.string.filter_library),
                icon = if (current == Screen.Library) Res.drawable.ic_library else Res.drawable.ic_library_outline,
                selected = current == Screen.Library,
                collapsed = collapsed,
                testTag = "nav-library",
                onClick = { onSelect(Screen.Library) },
            )
            SidebarItem(
                label = stringResource(Res.string.history),
                icon = Res.drawable.history,
                selected = current == Screen.History,
                collapsed = collapsed,
                testTag = "nav-history",
                onClick = { onSelect(Screen.History) },
            )
            SidebarItem(
                label = stringResource(Res.string.stats),
                icon = Res.drawable.trending_up,
                selected = current == Screen.Stats || current == Screen.YearInMusic,
                collapsed = collapsed,
                testTag = "nav-stats",
                onClick = { onSelect(Screen.Stats) },
            )
            val news = LocalNews.current
            if (news != null) {
                val unread by remember(news) { news.unread }.collectAsState(false)
                SidebarItem(
                    label = stringResource(Res.string.desktop_news),
                    icon = Res.drawable.newspaper,
                    selected = current == Screen.News || current is Screen.NewsArticle,
                    collapsed = collapsed,
                    testTag = "nav-news",
                    badge = unread,
                    onClick = { onSelect(Screen.News) },
                )
            }
            SidebarItem(
                label = stringResource(Res.string.settings),
                icon = if (current == Screen.Settings) Res.drawable.ic_settings else Res.drawable.ic_settings_outline,
                selected = current == Screen.Settings,
                collapsed = collapsed,
                testTag = "nav-settings",
                onClick = { onSelect(Screen.Settings) },
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)

            if (!collapsed) {
                Text(
                    stringResource(Res.string.desktop_pinned_playlists),
                    style = MaterialTheme.typography.labelMedium,
                    color = LocalYumaColors.current.textSecondary,
                    modifier = Modifier.padding(start = 12.dp, bottom = 4.dp),
                )
                if (pinned.isEmpty()) {
                    Text(
                        stringResource(Res.string.desktop_no_pinned_playlists),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalYumaColors.current.textSecondary,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(pinned, key = { it.id }) { playlist ->
                    SidebarItem(
                        label = playlist.title,
                        icon = Res.drawable.queue_music,
                        selected = current.key == playlist.key,
                        collapsed = collapsed,
                        testTag = "nav-${playlist.key}",
                        onClick = { onSelect(playlist) },
                    )
                }
            }
        }
    }
}

/** The app's icon, with its name when there is room. */
@Composable
private fun Brand(collapsed: Boolean) {
    Row(
        Modifier.fillMaxWidth().windowDrag().height(44.dp).padding(horizontal = if (collapsed) 0.dp else 8.dp),
        horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(painterResource(Res.drawable.yuma_app_icon), contentDescription = null, modifier = Modifier.size(28.dp))
        if (!collapsed) {
            Text("Yuma", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/** One row. When [collapsed] only the icon shows, with the label as a tooltip. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SidebarItem(
    label: String,
    icon: DrawableResource,
    selected: Boolean,
    collapsed: Boolean,
    testTag: String,
    onClick: () -> Unit,
    /** A dot on the icon: there is something new. */
    badge: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val colors = MaterialTheme.colorScheme
    val background =
        when {
            selected -> colors.primary.copy(alpha = 0.14f)
            hovered -> colors.onSurface.copy(alpha = 0.07f)
            else -> Color.Transparent
        }
    val content =
        when {
            selected -> colors.primary
            hovered -> colors.onSurface
            else -> colors.onSurfaceVariant
        }

    val row: @Composable () -> Unit = {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(background)
                    .hoverable(interaction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .selectable(selected = selected, role = Role.Tab, onClick = onClick)
                    .testTag(testTag)
                    .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.Start,
        ) {
            Box {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = if (collapsed) label else null,
                    tint = content,
                    modifier = Modifier.size(22.dp),
                )
                if (badge) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(colors.error)
                            .testTag("$testTag-badge"),
                    )
                }
            }
            if (!collapsed) {
                Spacer(Modifier.width(14.dp))
                Text(
                    label,
                    style = MaterialTheme.typography.titleSmall,
                    color = content,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    if (collapsed) {
        TooltipArea(
            tooltip = {
                Surface(shape = MaterialTheme.shapes.extraSmall, color = colors.inverseSurface, shadowElevation = 4.dp) {
                    Text(
                        label,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inverseOnSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            },
            content = row,
        )
    } else {
        row()
    }
}

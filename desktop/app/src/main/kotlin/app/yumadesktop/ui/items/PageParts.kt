/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.items

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Alignment
import app.yumadesktop.ui.library.DownloadedShortcut
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.yumadesktop.library.ContentFilter
import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.online.Load
import app.yumadesktop.online.OnlineApi
import app.yumadesktop.online.OnlinePages
import app.yumadesktop.online.PageLoader
import app.yumadesktop.player.QueueFiller
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.copy_link
import app.yumadesktop.resources.desktop_load_failed
import app.yumadesktop.resources.desktop_load_failed_hint
import app.yumadesktop.resources.link
import app.yumadesktop.resources.retry
import app.yumadesktop.spotify.SpotifyMatcher
import app.yumadesktop.spotify.SpotifySession
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.yds.ListItemPlaceholder
import app.yumadesktop.ui.yds.ShimmerHost
import app.yumadesktop.ui.yds.TextPlaceholder
import app.yumadesktop.ui.yds.YumaEmptyState
import app.yumadesktop.ui.yds.YumaMood
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** What the online pages are read with, and what plays long lists. */
class Online(
    val api: OnlineApi,
    val pages: OnlinePages,
    val filler: QueueFiller? = null,
    val spotify: SpotifySession? = null,
    val spotifyMatcher: SpotifyMatcher? = null,
)

/** Null where there is nothing to read online (some tests). */
val LocalOnline = staticCompositionLocalOf<Online?> { null }

val LocalNotices = staticCompositionLocalOf<Notices?> { null }

/** What to leave out of lists. Null while the saved choices are still being read. */
@Composable
fun pageFilter(): ContentFilter? {
    val library = LocalLibrary.current ?: return remember { ContentFilter() }
    val filter by library.contentFilter.collectAsState()
    return filter
}

/**
 * A page read from YouTube Music: grey shapes while it loads, a retry button when it fails,
 * then [content]. The page is kept under [key], so going back shows it at once.
 */
@Composable
fun <T> OnlinePage(
    key: String,
    fetch: suspend (OnlineApi) -> T,
    content: @Composable (T, PageLoader<T>) -> Unit,
) {
    val online = LocalOnline.current ?: return
    val loader = remember(online, key) { online.pages.page(key) { fetch(online.api) } }
    val state by loader.state.collectAsState()
    // A page that failed before is tried again when it is opened again.
    LaunchedEffect(loader) { if (loader.state.value is Load.Failed) loader.load() }
    when (val now = state) {
        is Load.Loading -> PageLoading()
        is Load.Failed -> PageFailed(loader::load)
        is Load.Ready -> content(now.value, loader)
    }
}

@Composable
private fun PageLoading() {
    ShimmerHost(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        TextPlaceholder(Modifier.padding(horizontal = 16.dp, vertical = 12.dp).width(280.dp), height = 28.dp)
        repeat(8) { ListItemPlaceholder(Modifier.fillMaxWidth()) }
    }
}

@Composable
private fun PageFailed(retry: () -> Unit) {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        YumaEmptyState(
            title = stringResource(Res.string.desktop_load_failed),
            subtitle = stringResource(Res.string.desktop_load_failed_hint),
            mood = YumaMood.Stress,
            modifier = Modifier.testTag("page-failed"),
            action = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    TextButton(onClick = retry, modifier = Modifier.testTag("page-retry")) {
                        Text(stringResource(Res.string.retry))
                    }
                    DownloadedShortcut()
                }
            },
        )
    }
}

/** A button of a page's header; [primary] is the filled one. */
@Composable
fun PageButton(
    label: String,
    icon: DrawableResource,
    testTag: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    enabled: Boolean = true,
) {
    val modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag(testTag)
    val content: @Composable RowScope.() -> Unit = {
        Icon(painterResource(icon), null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, maxLines = 1)
    }
    if (primary) {
        Button(onClick, modifier, enabled = enabled, content = content)
    } else {
        OutlinedButton(onClick, modifier, enabled = enabled, content = content)
    }
}

/** Puts [link] on the clipboard and says so. */
@Composable
fun CopyLinkButton(
    link: String,
    modifier: Modifier = Modifier,
) {
    val copy = rememberCopyLink()
    IconButton(
        onClick = { copy(link) },
        modifier = modifier.pointerHoverIcon(PointerIcon.Hand).testTag("page-link"),
    ) {
        Icon(painterResource(Res.drawable.link), stringResource(Res.string.copy_link))
    }
}

@Composable
fun rememberCopyLink(): (String) -> Unit {
    val clipboard = LocalClipboardManager.current
    val notices = LocalNotices.current
    return remember(clipboard, notices) {
        { link: String ->
            clipboard.setText(AnnotatedString(link))
            notices?.show(Notice.LinkCopied)
            Unit
        }
    }
}

/** A row of header buttons. */
@Composable
fun PageButtons(
    modifier: Modifier = Modifier,
    content: @Composable FlowRowScope.() -> Unit,
) {
    FlowRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}

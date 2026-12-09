/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextAlign
import app.yumadesktop.library.AutoPlaylistKind
import app.yumadesktop.resources.desktop_offline_hint
import app.yumadesktop.resources.downloaded_songs
import app.yumadesktop.ui.items.LocalMenuHost
import app.yumadesktop.ui.shell.Screen
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yumadesktop.download.DownloadMark
import app.yumadesktop.download.Downloads
import app.yumadesktop.download.QueueStop
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.action_download
import app.yumadesktop.resources.delete
import app.yumadesktop.resources.desktop_download_all
import app.yumadesktop.resources.desktop_download_failed
import app.yumadesktop.resources.desktop_download_paused
import app.yumadesktop.resources.desktop_download_running
import app.yumadesktop.resources.desktop_download_waiting
import app.yumadesktop.resources.desktop_downloaded
import app.yumadesktop.resources.desktop_downloads_stopped_bot
import app.yumadesktop.resources.desktop_downloads_stopped_disk
import app.yumadesktop.resources.desktop_downloads_stopped_network
import app.yumadesktop.resources.desktop_downloads_stopped_rate
import app.yumadesktop.resources.desktop_downloads_stopped_sign_in
import app.yumadesktop.resources.desktop_downloads_stopped_user
import app.yumadesktop.resources.desktop_remove_downloads
import app.yumadesktop.resources.desktop_remove_downloads_confirm
import app.yumadesktop.resources.download
import app.yumadesktop.resources.error
import app.yumadesktop.resources.offline
import app.yumadesktop.resources.pause
import app.yumadesktop.resources.remove_download
import app.yumadesktop.resources.retry
import app.yumadesktop.ui.items.PageButton
import app.yumadesktop.ui.theme.LocalYumaColors
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Downloading, for the marks, menus and buttons. Null where there is none (some tests). */
val LocalDownloads = staticCompositionLocalOf<Downloads?> { null }

/** Why the whole queue stopped, in words. */
val QueueStop.message: StringResource
    get() =
        when (this) {
            QueueStop.BOT_CHECK -> Res.string.desktop_downloads_stopped_bot
            QueueStop.SIGN_IN_REQUIRED -> Res.string.desktop_downloads_stopped_sign_in
            QueueStop.RATE_LIMITED -> Res.string.desktop_downloads_stopped_rate
            QueueStop.NETWORK -> Res.string.desktop_downloads_stopped_network
            QueueStop.DISK_FULL -> Res.string.desktop_downloads_stopped_disk
            QueueStop.BY_USER -> Res.string.desktop_downloads_stopped_user
        }

@Composable
fun downloadMark(songId: String): DownloadMark? {
    val downloads = LocalDownloads.current ?: return null
    val mark by remember(downloads, songId) { downloads.mark(songId) }.collectAsState(downloads.markNow(songId))
    return mark
}

@Composable
private fun DownloadMark.label(): String =
    when (this) {
        DownloadMark.Done -> stringResource(Res.string.desktop_downloaded)
        DownloadMark.Waiting -> stringResource(Res.string.desktop_download_waiting)
        is DownloadMark.Running -> stringResource(Res.string.desktop_download_running, percent ?: 0)
        DownloadMark.Paused -> stringResource(Res.string.desktop_download_paused)
        DownloadMark.Failed -> stringResource(Res.string.desktop_download_failed)
    }

val DownloadMark.tag: String
    get() =
        when (this) {
            DownloadMark.Done -> "download-done"
            DownloadMark.Waiting -> "download-waiting"
            is DownloadMark.Running -> "download-running"
            DownloadMark.Paused -> "download-paused"
            DownloadMark.Failed -> "download-failed"
        }

/** The picture of a mark; a ring that fills up while the song is being fetched. */
@Composable
private fun MarkIcon(
    mark: DownloadMark,
    size: Dp,
) {
    val quiet = LocalYumaColors.current.textSecondary
    val label = mark.label()
    val modifier = Modifier.size(size).testTag(mark.tag)
    if (mark is DownloadMark.Running) {
        val percent = mark.percent
        Box(modifier.semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
            if (percent == null) {
                CircularProgressIndicator(Modifier.size(size - 2.dp), strokeWidth = 2.dp)
            } else {
                CircularProgressIndicator(
                    progress = { percent / 100f },
                    modifier = Modifier.size(size - 2.dp),
                    trackColor = quiet.copy(alpha = 0.3f),
                    strokeWidth = 2.dp,
                )
            }
        }
        return
    }
    val icon =
        when (mark) {
            DownloadMark.Done -> Res.drawable.offline
            DownloadMark.Paused -> Res.drawable.pause
            DownloadMark.Failed -> Res.drawable.error
            else -> Res.drawable.download
        }
    val tint =
        when (mark) {
            DownloadMark.Done -> MaterialTheme.colorScheme.primary
            DownloadMark.Failed -> MaterialTheme.colorScheme.error
            else -> quiet.copy(alpha = 0.6f)
        }
    Icon(painterResource(icon), label, modifier, tint = tint)
}

/** The small mark on a song row; takes no room for a song that has nothing to do with downloads. */
@Composable
fun DownloadBadge(
    songId: String,
    modifier: Modifier = Modifier,
) {
    val mark = downloadMark(songId) ?: return
    Box(modifier.size(24.dp), contentAlignment = Alignment.Center) { MarkIcon(mark, 16.dp) }
}

/** The player's button: download, or take the download away again; a failed one is tried again. */
@Composable
fun DownloadButton(
    track: Track,
    modifier: Modifier = Modifier,
) {
    val downloads = LocalDownloads.current ?: return
    val mark = downloadMark(track.id)
    IconButton(
        onClick = {
            when (mark) {
                null -> downloads.download(listOf(track))
                DownloadMark.Failed -> downloads.resume(listOf(track.id))
                else -> downloads.remove(listOf(track.id))
            }
        },
        modifier = modifier.size(36.dp).pointerHoverIcon(PointerIcon.Hand).testTag("download-button"),
    ) {
        if (mark == null) {
            Icon(
                painterResource(Res.drawable.download),
                stringResource(Res.string.action_download),
                Modifier.size(18.dp),
                tint = LocalYumaColors.current.textSecondary,
            )
        } else {
            MarkIcon(mark, 18.dp)
        }
    }
}

/**
 * Under a page that could not be read: says that the downloaded songs still play, and opens them.
 * Shows nothing when there are none.
 */
@Composable
fun DownloadedShortcut() {
    val downloads = LocalDownloads.current ?: return
    val open = LocalMenuHost.current.open ?: return
    val done by downloads.done.collectAsState()
    if (done.isEmpty()) return
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(Res.string.desktop_offline_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = LocalYumaColors.current.textSecondary,
            textAlign = TextAlign.Center,
        )
        Button(
            onClick = { open(Screen.AutoPlaylist(AutoPlaylistKind.DOWNLOADED)) },
            modifier = Modifier.padding(top = 8.dp).pointerHoverIcon(PointerIcon.Hand).testTag("open-downloads"),
        ) {
            Text(stringResource(Res.string.downloaded_songs))
        }
    }
}

/** A song's lines in its right-click menu. */
@Composable
fun downloadChoices(track: Track): List<MenuAction> {
    val downloads = LocalDownloads.current ?: return emptyList()
    val mark = downloadMark(track.id)
    val download = stringResource(Res.string.action_download)
    val remove = stringResource(Res.string.remove_download)
    val retry = stringResource(Res.string.retry)
    return when (mark) {
        null -> listOf(MenuAction(download) { downloads.download(listOf(track)) })
        DownloadMark.Failed ->
            listOf(
                MenuAction(retry) { downloads.resume(listOf(track.id)) },
                MenuAction(remove) { downloads.remove(listOf(track.id)) },
            )
        else -> listOf(MenuAction(remove) { downloads.remove(listOf(track.id)) })
    }
}

/**
 * "Download all" and "Remove downloads" for an album or playlist whose songs are [tracks].
 * [withAll] hands over the whole list when only part of it has been read.
 */
@Composable
fun DownloadAllButtons(
    tracks: List<Track>,
    enabled: Boolean = true,
    withAll: ((List<Track>) -> Unit) -> Unit = { use -> use(tracks) },
) {
    val downloads = LocalDownloads.current ?: return
    // How many of the songs shown are here or on their way.
    val here by
        remember(downloads, tracks) {
            combine(downloads.done, downloads.waiting) { done, waiting ->
                tracks.count { it.id in done || it.id in waiting }
            }.distinctUntilChanged()
        }.collectAsState(0)
    var removing by remember { mutableStateOf<List<String>?>(null) }
    if (here < tracks.size) {
        PageButton(
            stringResource(Res.string.desktop_download_all),
            Res.drawable.download,
            "download-all",
            onClick = { withAll(downloads::download) },
            enabled = enabled,
        )
    }
    if (here > 0) {
        PageButton(
            stringResource(Res.string.desktop_remove_downloads),
            Res.drawable.delete,
            "remove-downloads",
            onClick = {
                withAll { all ->
                    removing = all.map { it.id }.filter { downloads.markNow(it) != null }.distinct()
                }
            },
            enabled = enabled,
        )
    }
    removing?.let { ids ->
        ConfirmDialog(
            text = stringResource(Res.string.desktop_remove_downloads_confirm, ids.size),
            confirm = stringResource(Res.string.delete),
            onConfirm = { downloads.remove(ids) },
            onDismiss = { removing = null },
        )
    }
}

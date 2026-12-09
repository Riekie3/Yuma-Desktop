/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.data.constants.SongSortType
import app.yumadesktop.download.DownloadItem
import app.yumadesktop.download.DownloadProblem
import app.yumadesktop.download.DownloadStatus
import app.yumadesktop.download.Downloads
import app.yumadesktop.download.QueueStop
import app.yumadesktop.library.toTrack
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.close
import app.yumadesktop.resources.desktop_download_paused
import app.yumadesktop.resources.desktop_download_running
import app.yumadesktop.resources.desktop_download_waiting
import app.yumadesktop.resources.desktop_downloads_empty_hint
import app.yumadesktop.resources.desktop_downloads_in_progress
import app.yumadesktop.resources.desktop_pause_all
import app.yumadesktop.resources.desktop_problem_damaged
import app.yumadesktop.resources.desktop_problem_no_stream
import app.yumadesktop.resources.desktop_problem_server
import app.yumadesktop.resources.desktop_problem_sign_in
import app.yumadesktop.resources.desktop_problem_unavailable
import app.yumadesktop.resources.desktop_resume_all
import app.yumadesktop.resources.download
import app.yumadesktop.resources.downloaded_songs
import app.yumadesktop.resources.no_downloads
import app.yumadesktop.resources.pause
import app.yumadesktop.resources.pause_download
import app.yumadesktop.resources.play
import app.yumadesktop.resources.remove_download
import app.yumadesktop.resources.resume_download
import app.yumadesktop.resources.retry
import app.yumadesktop.resources.sort_by_artist
import app.yumadesktop.resources.sort_by_create_date
import app.yumadesktop.resources.sort_by_name
import app.yumadesktop.resources.sync
import app.yumadesktop.settings.DownloadSortDescendingKey
import app.yumadesktop.settings.DownloadSortTypeKey
import app.yumadesktop.ui.images.SongArtwork
import app.yumadesktop.ui.theme.LocalYumaColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val DownloadProblem.message: StringResource
    get() =
        when (this) {
            DownloadProblem.UNAVAILABLE -> Res.string.desktop_problem_unavailable
            DownloadProblem.SIGN_IN_REQUIRED -> Res.string.desktop_problem_sign_in
            DownloadProblem.NO_STREAM -> Res.string.desktop_problem_no_stream
            DownloadProblem.SERVER -> Res.string.desktop_problem_server
            DownloadProblem.DAMAGED -> Res.string.desktop_problem_damaged
        }

/**
 * The songs kept on this computer (task 9.6): what is still being fetched or failed at the top,
 * then the downloaded songs with sorting, play and shuffle.
 */
@Composable
fun DownloadsList(
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
) {
    val library = LocalLibrary.current ?: return
    val downloads = LocalDownloads.current ?: return
    val settings = library.settings
    val sort = settings.savedSort(DownloadSortTypeKey, DownloadSortDescendingKey, SongSortType.CREATE_DATE) ?: return
    val songs by
        remember(library, sort) { library.browse.downloadedSongs(sort.type, sort.descending) }.collectAsState(null)
    val queue by downloads.queue.collectAsState()
    val tracks = remember(songs) { songs?.map { it.toTrack() } } ?: return

    if (tracks.isEmpty() && queue.items.isEmpty()) {
        EmptyList(
            Res.drawable.download,
            stringResource(Res.string.no_downloads) + "\n" + stringResource(Res.string.desktop_downloads_empty_hint),
        )
        return
    }

    ListWithScrollbar("downloads-list") {
        if (queue.items.isNotEmpty()) {
            item(key = "queue-header") { QueueHeader(downloads, queue.stopped, queue.items.size) }
            items(queue.items.size, key = { "queue-" + queue.items[it].track.id }) {
                QueueLine(downloads, queue.items[it], queue.stopped != null)
            }
            item(key = "queue-gap") { Spacer(Modifier.height(16.dp)) }
        }
        if (tracks.isNotEmpty()) {
            item(key = "downloaded-header") {
                Column {
                    Controls(
                        left = {
                            Text(
                                stringResource(Res.string.downloaded_songs),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        },
                    ) {
                        SortControl(
                            settings,
                            DownloadSortTypeKey,
                            DownloadSortDescendingKey,
                            sort,
                            listOf(
                                SongSortType.CREATE_DATE to stringResource(Res.string.sort_by_create_date),
                                SongSortType.NAME to stringResource(Res.string.sort_by_name),
                                SongSortType.ARTIST to stringResource(Res.string.sort_by_artist),
                            ),
                        )
                    }
                    PlayButtons(tracks, onPlay)
                }
            }
            items(tracks.size, key = { tracks[it].id }) { index ->
                TrackRow(
                    track = tracks[index],
                    playing = tracks[index].id == nowPlayingId,
                    onClick = onPlay?.let { start -> { start(tracks, index) } },
                    testTag = "downloaded-song",
                )
            }
        }
    }
}

@Composable
private fun QueueHeader(
    downloads: Downloads,
    stopped: QueueStop?,
    count: Int,
) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.desktop_downloads_in_progress, count),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { if (stopped == null) downloads.pauseAll() else downloads.resumeAll() },
                modifier =
                    Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag(if (stopped == null) "queue-pause-all" else "queue-resume-all"),
            ) {
                Text(stringResource(if (stopped == null) Res.string.desktop_pause_all else Res.string.desktop_resume_all))
            }
        }
        if (stopped != null) {
            Text(
                stringResource(stopped.message),
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (stopped == QueueStop.BY_USER) {
                        LocalYumaColors.current.textSecondary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                modifier = Modifier.testTag("queue-stopped"),
            )
        }
    }
}

@Composable
private fun QueueLine(
    downloads: Downloads,
    item: DownloadItem,
    queueStopped: Boolean,
) {
    val track = item.track
    val problem = item.problem
    val status =
        when (item.status) {
            DownloadStatus.QUEUED -> stringResource(Res.string.desktop_download_waiting)
            DownloadStatus.PAUSED -> stringResource(Res.string.desktop_download_paused)
            DownloadStatus.RUNNING -> {
                val percent = item.total?.takeIf { it > 0 }?.let { (item.bytes * 100 / it).toInt() } ?: 0
                stringResource(Res.string.desktop_download_running, percent)
            }
            DownloadStatus.FAILED -> stringResource((problem ?: DownloadProblem.DAMAGED).message)
        }
    Row(
        Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp).testTag("queued-song"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SongArtwork(track.thumbnailUrl, 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(track.artists, status).filter { it.isNotBlank() }.joinToString(" • "),
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (item.status == DownloadStatus.FAILED) {
                        MaterialTheme.colorScheme.error
                    } else {
                        LocalYumaColors.current.textSecondary
                    },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DownloadBadge(track.id)
        val ids = listOf(track.id)
        when (item.status) {
            DownloadStatus.FAILED ->
                HeaderIcon(Res.drawable.sync, stringResource(Res.string.retry), "queue-retry") { downloads.resume(ids) }
            DownloadStatus.PAUSED ->
                HeaderIcon(Res.drawable.play, stringResource(Res.string.resume_download), "queue-resume") {
                    downloads.resume(ids)
                }
            // While everything is stopped, only "Resume all" starts anything.
            else ->
                if (!queueStopped) {
                    HeaderIcon(Res.drawable.pause, stringResource(Res.string.pause_download), "queue-pause") {
                        downloads.pause(ids)
                    }
                }
        }
        HeaderIcon(Res.drawable.close, stringResource(Res.string.remove_download), "queue-remove") { downloads.remove(ids) }
    }
}

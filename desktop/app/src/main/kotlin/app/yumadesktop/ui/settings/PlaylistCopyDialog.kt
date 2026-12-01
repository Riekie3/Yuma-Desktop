/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Follows app/src/main/kotlin/moe/rukamori/archivetune/ui/menu/PlaylistCopyDialog.kt @ 525b6cf:
 * choose where to copy, watch the progress, then read the match report (what was copied and
 * which songs were not, with the reason). At most five failures are listed.
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.playlistcopy.CopyFailure
import app.yumadesktop.playlistcopy.CopyFailureReason
import app.yumadesktop.playlistcopy.PlaylistCopyController
import app.yumadesktop.playlistcopy.PlaylistCopyDestination
import app.yumadesktop.playlistcopy.PlaylistCopyRequest
import app.yumadesktop.playlistcopy.PlaylistCopySource
import app.yumadesktop.playlistcopy.PlaylistCopyStage
import app.yumadesktop.playlistcopy.PlaylistCopyState
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.cancel
import app.yumadesktop.resources.close
import app.yumadesktop.resources.copy_choose_target
import app.yumadesktop.resources.copy_complete
import app.yumadesktop.resources.copy_failed
import app.yumadesktop.resources.copy_failure_item
import app.yumadesktop.resources.copy_matching
import app.yumadesktop.resources.copy_missing
import app.yumadesktop.resources.copy_new_youtube
import app.yumadesktop.resources.copy_reading
import app.yumadesktop.resources.copy_reason_no_match
import app.yumadesktop.resources.copy_reason_search_failed
import app.yumadesktop.resources.copy_retry_missing
import app.yumadesktop.resources.copy_writing
import app.yumadesktop.resources.desktop_copy_matched
import app.yumadesktop.resources.desktop_copy_more
import app.yumadesktop.resources.desktop_copy_needs_sign_in
import app.yumadesktop.resources.desktop_copy_new_local
import app.yumadesktop.resources.desktop_copy_new_local_description
import app.yumadesktop.resources.desktop_copy_new_youtube_description
import app.yumadesktop.resources.desktop_copy_to_playlist
import app.yumadesktop.resources.retry
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The most failed songs listed by name; the rest are counted. As on Android. */
internal const val MaxListedCopyFailures = 5

/** Copies a Spotify playlist (task 7.3): where to, the progress, and the match report. */
@Composable
internal fun PlaylistCopyDialog(
    source: PlaylistCopySource,
    copy: PlaylistCopyController,
    youTubeSignedIn: Boolean,
    onDismiss: () -> Unit,
) {
    val state by copy.state.collectAsState()
    // A report left from an earlier copy is not shown for this one; leaving stops a copy under way.
    DisposableEffect(copy) {
        copy.dismiss()
        onDispose { copy.dismiss() }
    }
    val close = onDismiss

    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(Res.string.desktop_copy_to_playlist)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("copy-dialog"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (val current = state) {
                    PlaylistCopyState.Idle -> {
                        Text(stringResource(Res.string.copy_choose_target))
                        TargetRow(
                            stringResource(Res.string.copy_new_youtube),
                            stringResource(Res.string.desktop_copy_new_youtube_description),
                            "copy-new-youtube",
                            enabled = youTubeSignedIn,
                        ) { copy.start(PlaylistCopyRequest(source, PlaylistCopyDestination.NewYouTube(source.name))) }
                        if (!youTubeSignedIn) {
                            Text(
                                stringResource(Res.string.desktop_copy_needs_sign_in),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.testTag("copy-needs-sign-in"),
                            )
                        }
                        TargetRow(
                            stringResource(Res.string.desktop_copy_new_local),
                            stringResource(Res.string.desktop_copy_new_local_description),
                            "copy-new-local",
                            enabled = true,
                        ) { copy.start(PlaylistCopyRequest(source, PlaylistCopyDestination.NewLocal(source.name))) }
                    }
                    is PlaylistCopyState.Running -> {
                        val progress = current.progress
                        Text(
                            when (progress.stage) {
                                PlaylistCopyStage.READING -> stringResource(Res.string.copy_reading)
                                PlaylistCopyStage.MATCHING -> stringResource(Res.string.copy_matching, progress.completed, progress.total)
                                PlaylistCopyStage.WRITING -> stringResource(Res.string.copy_writing)
                            },
                            modifier = Modifier.testTag("copy-progress-text"),
                        )
                        if (progress.stage == PlaylistCopyStage.MATCHING && progress.total > 0) {
                            LinearProgressIndicator(progress = { progress.completed / progress.total.toFloat() }, modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                    is PlaylistCopyState.Success -> {
                        val result = current.result
                        Text(
                            pluralStringResource(Res.plurals.copy_complete, result.added, result.added),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.testTag("copy-done"),
                        )
                        Text(
                            stringResource(Res.string.desktop_copy_matched, result.total - result.failed.size, result.total),
                            modifier = Modifier.testTag("copy-matched"),
                        )
                        FailureList(result.failed)
                    }
                    is PlaylistCopyState.Failure -> {
                        Text(stringResource(Res.string.copy_failed), Modifier.testTag("copy-failed"))
                        FailureList(current.failed)
                    }
                }
            }
        },
        confirmButton = {
            when (val current = state) {
                is PlaylistCopyState.Success ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (current.result.failed.isNotEmpty()) {
                            TextButton(onClick = copy::retry, modifier = Modifier.testTag("copy-retry")) {
                                Text(stringResource(Res.string.copy_retry_missing))
                            }
                        }
                        TextButton(onClick = close, modifier = Modifier.testTag("copy-close")) { Text(stringResource(Res.string.close)) }
                    }
                is PlaylistCopyState.Failure ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = copy::retry, modifier = Modifier.testTag("copy-retry")) { Text(stringResource(Res.string.retry)) }
                        TextButton(onClick = close, modifier = Modifier.testTag("copy-close")) { Text(stringResource(Res.string.close)) }
                    }
                else ->
                    TextButton(onClick = close, modifier = Modifier.testTag("copy-close")) { Text(stringResource(Res.string.cancel)) }
            }
        },
    )
}

@Composable
private fun TargetRow(
    title: String,
    description: String,
    testTag: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onClick) else Modifier)
            .testTag(testTag)
            .padding(vertical = 8.dp),
    ) {
        SettingTexts(title, description)
    }
}

@Composable
private fun FailureList(failed: List<CopyFailure>) {
    if (failed.isEmpty()) return
    Text(
        pluralStringResource(Res.plurals.copy_missing, failed.size, failed.size),
        modifier = Modifier.padding(top = 8.dp).testTag("copy-missing"),
    )
    failed.take(MaxListedCopyFailures).forEach { failure ->
        val reason =
            stringResource(
                when (failure.reason) {
                    CopyFailureReason.NO_MATCH -> Res.string.copy_reason_no_match
                    CopyFailureReason.SEARCH_FAILED -> Res.string.copy_reason_search_failed
                },
            )
        Text(
            stringResource(Res.string.copy_failure_item, failure.title, failure.artist, reason),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            modifier = Modifier.testTag("copy-failure"),
        )
    }
    if (failed.size > MaxListedCopyFailures) {
        Text(
            stringResource(Res.string.desktop_copy_more, failed.size - MaxListedCopyFailures),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

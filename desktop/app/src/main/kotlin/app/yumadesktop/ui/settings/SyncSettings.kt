/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.cancel
import app.yumadesktop.resources.desktop_choose_playlists
import app.yumadesktop.resources.desktop_choose_playlists_help
import app.yumadesktop.resources.desktop_choose_playlists_none
import app.yumadesktop.resources.desktop_save
import app.yumadesktop.resources.desktop_sync_description
import app.yumadesktop.resources.desktop_sync_done
import app.yumadesktop.resources.desktop_sync_failed
import app.yumadesktop.resources.desktop_sync_now
import app.yumadesktop.resources.desktop_sync_part_albums
import app.yumadesktop.resources.desktop_sync_part_artists
import app.yumadesktop.resources.desktop_sync_part_library
import app.yumadesktop.resources.desktop_sync_part_liked
import app.yumadesktop.resources.desktop_sync_part_playlists
import app.yumadesktop.resources.desktop_sync_parts_failed
import app.yumadesktop.resources.desktop_sync_running
import app.yumadesktop.resources.desktop_sync_skipped
import app.yumadesktop.resources.desktop_sync_starting
import app.yumadesktop.resources.yt_sync
import app.yumadesktop.sync.SyncController
import app.yumadesktop.sync.SyncController.State
import app.yumadesktop.sync.SyncPart
import app.yumadesktop.sync.SyncSummary
import app.yumadesktop.ui.theme.LocalYumaColors
import app.yumadesktop.youtube.SavedAccount
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The library sync of the account in use: the switch, "Sync now" and which playlists (task 4.4). */
@Composable
fun SyncSettings(
    account: SavedAccount,
    sync: SyncController,
) {
    val state by sync.state.collectAsState()
    var choosing by remember(account.id) { mutableStateOf(false) }

    ToggleRow(
        checked = account.ytmSync,
        title = stringResource(Res.string.yt_sync),
        description = stringResource(Res.string.desktop_sync_description),
        testTag = "account-sync-switch",
        enabled = true,
    ) { sync.setEnabled(account.id, it) }
    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = sync::syncNow,
            enabled = account.ytmSync && state !is State.Running,
            modifier = Modifier.testTag("account-sync-now"),
        ) { Text(stringResource(Res.string.desktop_sync_now)) }
        TextButton(
            onClick = { choosing = true },
            enabled = account.ytmSync,
            modifier = Modifier.testTag("account-choose-playlists"),
        ) { Text(stringResource(Res.string.desktop_choose_playlists)) }
    }
    if (account.ytmSync) SyncStatus(state)

    if (choosing) {
        PlaylistChoiceDialog(
            sync = sync,
            chosen = account.selectedPlaylists,
            onSave = { ids ->
                choosing = false
                sync.choosePlaylists(account.id, ids)
            },
            onDismiss = { choosing = false },
        )
    }
}

@Composable
private fun SyncStatus(state: State) {
    when (state) {
        State.Idle -> Unit
        is State.Running ->
            Column(Modifier.fillMaxWidth().testTag("sync-progress"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val part = state.part
                Text(
                    if (part == null) {
                        stringResource(Res.string.desktop_sync_starting)
                    } else {
                        stringResource(Res.string.desktop_sync_running, stringResource(part.label))
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        is State.Done -> Summary(state.summary)
        State.Failed -> StatusText(stringResource(Res.string.desktop_sync_failed))
    }
}

@Composable
private fun Summary(summary: SyncSummary) {
    if (summary.failed.size == SyncPart.entries.size) {
        StatusText(stringResource(Res.string.desktop_sync_failed))
        return
    }
    val lines = mutableListOf<String>()
    lines +=
        stringResource(
            Res.string.desktop_sync_done,
            summary.count(SyncPart.LIKED_SONGS),
            summary.count(SyncPart.LIBRARY_SONGS),
            summary.count(SyncPart.ALBUMS),
            summary.count(SyncPart.ARTISTS),
            summary.count(SyncPart.PLAYLISTS),
        )
    if (summary.failed.isNotEmpty()) {
        val names = SyncPart.entries.filter { it in summary.failed }.map { stringResource(it.label) }
        lines += stringResource(Res.string.desktop_sync_parts_failed, names.joinToString(", "))
    }
    if (summary.skipped > 0) lines += stringResource(Res.string.desktop_sync_skipped, summary.skipped)
    StatusText(lines.joinToString("\n"))
}

@Composable
private fun StatusText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = LocalYumaColors.current.textSecondary,
        modifier = Modifier.testTag("sync-status"),
    )
}

@Composable
private fun PlaylistChoiceDialog(
    sync: SyncController,
    chosen: Set<String>,
    onSave: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val found by remember(sync) { sync.playlists }.collectAsState(null)
    var ticked by remember { mutableStateOf(chosen) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.desktop_choose_playlists)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val playlists = found.orEmpty()
                if (found != null && playlists.isEmpty()) {
                    Text(stringResource(Res.string.desktop_choose_playlists_none), style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(stringResource(Res.string.desktop_choose_playlists_help), style = MaterialTheme.typography.bodySmall)
                }
                LazyColumn(Modifier.heightIn(max = 320.dp).testTag("sync-playlist-list")) {
                    items(playlists, key = { it.browseId }) { playlist ->
                        val isTicked = playlist.browseId in ticked
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .toggleable(isTicked, role = Role.Checkbox) { on ->
                                    ticked = if (on) ticked + playlist.browseId else ticked - playlist.browseId
                                }.padding(vertical = 4.dp)
                                .testTag("sync-playlist"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Checkbox(checked = isTicked, onCheckedChange = null)
                            Text(playlist.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                // Only playlists that still exist are kept in the choice.
                onClick = { onSave(ticked.intersect(found.orEmpty().mapTo(HashSet()) { it.browseId })) },
                enabled = !found.isNullOrEmpty(),
                modifier = Modifier.testTag("dialog-confirm"),
            ) { Text(stringResource(Res.string.desktop_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("dialog-cancel")) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}

private val SyncPart.label: StringResource
    get() =
        when (this) {
            SyncPart.LIKED_SONGS -> Res.string.desktop_sync_part_liked
            SyncPart.LIBRARY_SONGS -> Res.string.desktop_sync_part_library
            SyncPart.ALBUMS -> Res.string.desktop_sync_part_albums
            SyncPart.ARTISTS -> Res.string.desktop_sync_part_artists
            SyncPart.PLAYLISTS -> Res.string.desktop_sync_part_playlists
        }

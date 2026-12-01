/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.account.SignInController
import app.yumadesktop.account.SignInMethod
import app.yumadesktop.account.SignInService
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_account_reading
import app.yumadesktop.resources.close
import app.yumadesktop.resources.desktop_copy_to_playlist
import app.yumadesktop.resources.desktop_sign_out
import app.yumadesktop.resources.desktop_signed_in_browser
import app.yumadesktop.resources.desktop_signed_in_cookie
import app.yumadesktop.resources.desktop_spotify
import app.yumadesktop.resources.desktop_spotify_description
import app.yumadesktop.resources.desktop_spotify_loading
import app.yumadesktop.resources.spotify_account
import app.yumadesktop.resources.desktop_spotify_paste
import app.yumadesktop.resources.desktop_spotify_paste_help
import app.yumadesktop.resources.desktop_spotify_paste_title
import app.yumadesktop.resources.desktop_spotify_playlist_by
import app.yumadesktop.resources.desktop_spotify_playlist_songs
import app.yumadesktop.resources.desktop_spotify_playlists
import app.yumadesktop.resources.desktop_spotify_playlists_failed
import app.yumadesktop.resources.desktop_spotify_playlists_none
import app.yumadesktop.resources.desktop_spotify_sign_in
import app.yumadesktop.resources.desktop_spotify_sign_out_confirm
import app.yumadesktop.resources.retry
import app.yumadesktop.playlistcopy.PlaylistCopyController
import app.yumadesktop.playlistcopy.PlaylistCopySource
import app.yumadesktop.spotify.SpotifyPlaylistSummary
import app.yumadesktop.spotify.SpotifyProfile
import app.yumadesktop.spotify.SpotifySession
import app.yumadesktop.spotify.SpotifyState
import app.yumadesktop.ui.library.ConfirmDialog
import app.yumadesktop.ui.theme.LocalYumaColors
import coil3.compose.AsyncImage
import org.jetbrains.compose.resources.stringResource

/** The "Spotify" part of Settings (task 4.6): signing in and out, and the account's playlists. */
@Composable
internal fun SpotifySettings(
    spotify: SpotifySession,
    signIn: SignInController,
    copy: PlaylistCopyController? = null,
    youTubeSignedIn: Boolean = false,
) {
    LaunchedEffect(spotify) { runCatching { spotify.load() } }
    val account by spotify.state.collectAsState()
    val state by signIn.state.collectAsState()
    val service by signIn.service.collectAsState()
    var pasting by remember { mutableStateOf(false) }
    var confirmingSignOut by remember { mutableStateOf(false) }
    var showingPlaylists by remember { mutableStateOf(false) }

    SettingsSection(stringResource(Res.string.desktop_spotify))
    when (val current = account) {
        SpotifyState.Unknown -> Description(stringResource(Res.string.desktop_account_reading))
        SpotifyState.SignedOut -> {
            Description(stringResource(Res.string.desktop_spotify_description))
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = signIn::signInToSpotify,
                    enabled = !signIn.isBusy,
                    modifier = Modifier.testTag("spotify-sign-in"),
                ) { Text(stringResource(Res.string.desktop_spotify_sign_in)) }
                TextButton(
                    onClick = { pasting = true },
                    enabled = !signIn.isBusy,
                    modifier = Modifier.testTag("spotify-paste-cookie"),
                ) { Text(stringResource(Res.string.desktop_spotify_paste)) }
            }
        }
        is SpotifyState.SignedIn -> {
            SpotifyAccountRow(current.profile, enabled = !signIn.isBusy, onSignOut = { confirmingSignOut = true })
            OutlinedButton(
                onClick = { showingPlaylists = true },
                modifier = Modifier.padding(bottom = 8.dp).testTag("spotify-playlists"),
            ) { Text(stringResource(Res.string.desktop_spotify_playlists)) }
        }
    }
    if (service == SignInService.SPOTIFY) Progress(state, signIn, service)

    if (pasting) {
        PasteCookieDialog(
            title = stringResource(Res.string.desktop_spotify_paste_title),
            help = stringResource(Res.string.desktop_spotify_paste_help),
            onSignIn = { cookie ->
                pasting = false
                signIn.signInToSpotifyWithCookie(cookie)
            },
            onDismiss = { pasting = false },
        )
    }
    if (confirmingSignOut) {
        ConfirmDialog(
            text = stringResource(Res.string.desktop_spotify_sign_out_confirm),
            confirm = stringResource(Res.string.desktop_sign_out),
            onConfirm = signIn::signOutOfSpotify,
            onDismiss = { confirmingSignOut = false },
        )
    }
    if (showingPlaylists && account is SpotifyState.SignedIn) {
        SpotifyPlaylistsDialog(spotify, copy, youTubeSignedIn, onDismiss = { showingPlaylists = false })
    }
}

@Composable
private fun SpotifyAccountRow(
    profile: SpotifyProfile,
    enabled: Boolean,
    onSignOut: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("spotify-signed-in"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(profile.avatarUrl, 48.dp, "spotify-avatar")
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                profile.name.ifBlank { stringResource(Res.string.spotify_account) },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("spotify-name"),
            )
            Text(
                stringResource(
                    if (profile.method == SignInMethod.BROWSER) Res.string.desktop_signed_in_browser else Res.string.desktop_signed_in_cookie,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = LocalYumaColors.current.textSecondary,
            )
        }
        OutlinedButton(onClick = onSignOut, enabled = enabled, modifier = Modifier.testTag("spotify-sign-out")) {
            Text(stringResource(Res.string.desktop_sign_out))
        }
    }
}

private sealed interface PlaylistsLoad {
    data object Loading : PlaylistsLoad

    data object Failed : PlaylistsLoad

    data class Loaded(
        val playlists: List<SpotifyPlaylistSummary>,
    ) : PlaylistsLoad
}

/** The account's Spotify playlists, read when the dialog opens. */
@Composable
private fun SpotifyPlaylistsDialog(
    spotify: SpotifySession,
    copy: PlaylistCopyController?,
    youTubeSignedIn: Boolean,
    onDismiss: () -> Unit,
) {
    var copying by remember { mutableStateOf<SpotifyPlaylistSummary?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var load by remember { mutableStateOf<PlaylistsLoad>(PlaylistsLoad.Loading) }
    LaunchedEffect(attempt) {
        load = PlaylistsLoad.Loading
        load = spotify.playlists().fold({ PlaylistsLoad.Loaded(it) }, { PlaylistsLoad.Failed })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.desktop_spotify_playlists)) },
        text = {
            when (val now = load) {
                PlaylistsLoad.Loading ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("spotify-playlists-loading")) {
                        Text(stringResource(Res.string.desktop_spotify_loading))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                PlaylistsLoad.Failed ->
                    Text(stringResource(Res.string.desktop_spotify_playlists_failed), Modifier.testTag("spotify-playlists-failed"))
                is PlaylistsLoad.Loaded ->
                    if (now.playlists.isEmpty()) {
                        Text(stringResource(Res.string.desktop_spotify_playlists_none), Modifier.testTag("spotify-playlists-none"))
                    } else {
                        LazyColumn(
                            Modifier.heightIn(max = 420.dp).testTag("spotify-playlists-list"),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(now.playlists, key = { it.id }) { PlaylistRow(it, onCopy = if (copy != null) ({ copying = it }) else null) }
                        }
                    }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("dialog-confirm")) {
                Text(stringResource(Res.string.close))
            }
        },
        dismissButton = {
            if (load == PlaylistsLoad.Failed) {
                TextButton(onClick = { attempt++ }, modifier = Modifier.testTag("spotify-playlists-retry")) {
                    Text(stringResource(Res.string.retry))
                }
            }
        },
    )
    val chosen = copying
    if (chosen != null && copy != null) {
        PlaylistCopyDialog(PlaylistCopySource(chosen.id, chosen.name, chosen.imageUrl), copy, youTubeSignedIn) { copying = null }
    }
}

@Composable
private fun PlaylistRow(
    playlist: SpotifyPlaylistSummary,
    onCopy: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth().testTag("spotify-playlist"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val shape = RoundedCornerShape(4.dp)
        Box(Modifier.size(40.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)) {
            if (playlist.imageUrl != null) {
                AsyncImage(
                    model = playlist.imageUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(40.dp),
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(playlist.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val detail =
                listOfNotNull(
                    playlist.owner?.let { stringResource(Res.string.desktop_spotify_playlist_by, it) },
                    playlist.trackCount?.let { stringResource(Res.string.desktop_spotify_playlist_songs, it) },
                ).joinToString("  ·  ")
            if (detail.isNotEmpty()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = LocalYumaColors.current.textSecondary, maxLines = 1)
            }
        }
        if (onCopy != null) {
            TextButton(onClick = onCopy, modifier = Modifier.testTag("spotify-playlist-copy")) {
                Text(stringResource(Res.string.desktop_copy_to_playlist))
            }
        }
    }
}

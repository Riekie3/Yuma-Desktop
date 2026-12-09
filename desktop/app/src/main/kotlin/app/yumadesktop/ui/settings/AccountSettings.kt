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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yumadesktop.account.AccountProfile
import app.yumadesktop.account.SignInController
import app.yumadesktop.account.SignInController.State
import app.yumadesktop.account.SignInMethod
import app.yumadesktop.account.SignInProblem
import app.yumadesktop.account.SignInService
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_spotify_checking
import app.yumadesktop.resources.desktop_spotify_in_browser
import app.yumadesktop.resources.desktop_spotify_network
import app.yumadesktop.resources.desktop_spotify_no_cookie
import app.yumadesktop.resources.desktop_spotify_refused
import app.yumadesktop.resources.account
import app.yumadesktop.resources.cancel
import app.yumadesktop.resources.desktop_account_description
import app.yumadesktop.resources.desktop_account_reading
import app.yumadesktop.resources.add_another_account
import app.yumadesktop.resources.desktop_remove_account_confirm
import app.yumadesktop.resources.desktop_switch_account
import app.yumadesktop.resources.remove_account
import app.yumadesktop.resources.saved_accounts
import app.yumadesktop.sync.SyncController
import app.yumadesktop.resources.desktop_browser_download_text
import app.yumadesktop.resources.desktop_browser_download_title
import app.yumadesktop.resources.desktop_checking_account
import app.yumadesktop.resources.close
import app.yumadesktop.resources.desktop_cookie
import app.yumadesktop.resources.action_download
import app.yumadesktop.resources.desktop_downloading_browser
import app.yumadesktop.resources.desktop_in_browser
import app.yumadesktop.resources.desktop_paste_cookie
import app.yumadesktop.resources.desktop_paste_cookie_help
import app.yumadesktop.resources.desktop_paste_cookie_title
import app.yumadesktop.resources.desktop_preparing_browser
import app.yumadesktop.resources.desktop_sign_in
import app.yumadesktop.resources.desktop_sign_in_bad_download
import app.yumadesktop.resources.desktop_sign_in_browser_failed
import app.yumadesktop.resources.desktop_sign_in_download_failed
import app.yumadesktop.resources.desktop_sign_in_failed
import app.yumadesktop.resources.desktop_sign_in_network
import app.yumadesktop.resources.desktop_sign_in_no_account
import app.yumadesktop.resources.desktop_sign_in_no_cookie
import app.yumadesktop.resources.desktop_sign_in_no_space
import app.yumadesktop.resources.desktop_sign_in_refused
import app.yumadesktop.resources.desktop_sign_in_restart
import app.yumadesktop.resources.desktop_sign_in_save_failed
import app.yumadesktop.resources.desktop_sign_out
import app.yumadesktop.resources.desktop_sign_out_confirm
import app.yumadesktop.resources.desktop_signed_in_browser
import app.yumadesktop.resources.desktop_signed_in_cookie
import app.yumadesktop.ui.library.ConfirmDialog
import app.yumadesktop.ui.shell.reportsTextFocus
import app.yumadesktop.ui.theme.LocalYumaColors
import app.yumadesktop.youtube.AccountState
import app.yumadesktop.youtube.SavedAccount
import app.yumadesktop.youtube.YouTubeSession
import coil3.compose.AsyncImage
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The "Account" part of Settings: who is signed in, signing in and out (task 4.1), and the
 * other saved accounts to switch to (task 4.3).
 */
@Composable
fun AccountSettings(
    session: YouTubeSession,
    signIn: SignInController,
    sync: SyncController? = null,
) {
    LaunchedEffect(session) { runCatching { session.loadAccount() } }
    val account by session.accountState.collectAsState()
    val saved by session.savedAccounts.collectAsState()
    val state by signIn.state.collectAsState()
    val service by signIn.service.collectAsState()
    var pasting by remember { mutableStateOf(false) }
    var confirmingSignOut by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<SavedAccount?>(null) }

    SettingsSection(stringResource(Res.string.account))
    when (val current = account) {
        AccountState.Unknown -> Description(stringResource(Res.string.desktop_account_reading))
        AccountState.SignedOut -> Description(stringResource(Res.string.desktop_account_description))
        is AccountState.SignedIn -> {
            SignedInRow(current.profile) { confirmingSignOut = true }
            val inUse = saved.firstOrNull { it.id == current.id }
            if (sync != null && inUse != null) SyncSettings(inUse, sync)
        }
    }
    val others = saved.filterNot { it.isActive }
    if (others.isNotEmpty()) {
        Text(
            stringResource(Res.string.saved_accounts),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(top = 8.dp),
        )
        others.forEach { other ->
            SavedAccountRow(
                other,
                enabled = !signIn.isBusy,
                onSwitch = { signIn.switchAccount(other.id) },
                onRemove = { removing = other },
            )
        }
    }
    if (account != AccountState.Unknown) {
        // Signed out these sign in; signed in they add a further account.
        val signedIn = account is AccountState.SignedIn
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (signedIn) {
                OutlinedButton(
                    onClick = signIn::signInWithBrowser,
                    enabled = !signIn.isBusy,
                    modifier = Modifier.testTag("account-add"),
                ) { Text(stringResource(Res.string.add_another_account)) }
            } else {
                Button(
                    onClick = signIn::signInWithBrowser,
                    enabled = !signIn.isBusy,
                    modifier = Modifier.testTag("account-sign-in"),
                ) { Text(stringResource(Res.string.desktop_sign_in)) }
            }
            TextButton(
                onClick = { pasting = true },
                enabled = !signIn.isBusy,
                modifier = Modifier.testTag("account-paste-cookie"),
            ) { Text(stringResource(Res.string.desktop_paste_cookie)) }
        }
    }
    if (service == SignInService.YOUTUBE) Progress(state, signIn, service)
    if (pasting) {
        PasteCookieDialog(
            title = stringResource(Res.string.desktop_paste_cookie_title),
            help = stringResource(Res.string.desktop_paste_cookie_help),
            onSignIn = { cookie ->
                pasting = false
                signIn.signInWithCookie(cookie)
            },
            onDismiss = { pasting = false },
        )
    }
    if (confirmingSignOut) {
        ConfirmDialog(
            text = stringResource(Res.string.desktop_sign_out_confirm),
            confirm = stringResource(Res.string.desktop_sign_out),
            onConfirm = signIn::signOut,
            onDismiss = { confirmingSignOut = false },
        )
    }
    removing?.let { account ->
        ConfirmDialog(
            text = stringResource(Res.string.desktop_remove_account_confirm, account.profile.name),
            confirm = stringResource(Res.string.remove_account),
            onConfirm = { signIn.removeAccount(account.id) },
            onDismiss = { removing = null },
        )
    }
}

/**
 * The sign-in questions and problems both services share (YouTube Music and Spotify): shown
 * over whichever settings page started it.
 */
@Composable
internal fun SignInDialogs(signIn: SignInController) {
    val state by signIn.state.collectAsState()
    val service by signIn.service.collectAsState()
    when (val now = state) {
        is State.ConfirmDownload ->
            AlertDialog(
                onDismissRequest = signIn::cancel,
                title = { Text(stringResource(Res.string.desktop_browser_download_title)) },
                text = {
                    Text(
                        stringResource(Res.string.desktop_browser_download_text, sizeText(now.downloadBytes), sizeText(now.installedBytes)),
                    )
                },
                confirmButton = {
                    TextButton(onClick = signIn::confirmDownload, modifier = Modifier.testTag("dialog-confirm")) {
                        Text(stringResource(Res.string.action_download))
                    }
                },
                dismissButton = {
                    TextButton(onClick = signIn::cancel, modifier = Modifier.testTag("dialog-cancel")) {
                        Text(stringResource(Res.string.cancel))
                    }
                },
            )
        is State.Failed ->
            AlertDialog(
                onDismissRequest = signIn::cancel,
                title = { Text(stringResource(Res.string.desktop_sign_in_failed)) },
                text = { Text(stringResource(problemText(now.problem, service)), Modifier.testTag("account-problem")) },
                confirmButton = {
                    TextButton(onClick = signIn::cancel, modifier = Modifier.testTag("dialog-confirm")) {
                        Text(stringResource(Res.string.close))
                    }
                },
            )
        else -> Unit
    }
}

@Composable
private fun SavedAccountRow(
    account: SavedAccount,
    enabled: Boolean,
    onSwitch: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("saved-account"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(account.profile.thumbnailUrl, 36.dp, "saved-account-avatar")
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                account.profile.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Detail(account.profile)
        }
        OutlinedButton(onClick = onSwitch, enabled = enabled, modifier = Modifier.testTag("account-switch")) {
            Text(stringResource(Res.string.desktop_switch_account))
        }
        TextButton(onClick = onRemove, enabled = enabled, modifier = Modifier.testTag("account-remove")) {
            Text(stringResource(Res.string.remove_account))
        }
    }
}

@Composable
internal fun Avatar(
    url: String?,
    size: Dp,
    testTag: String,
) {
    val placeholder = MaterialTheme.colorScheme.surfaceVariant
    Box(Modifier.size(size).clip(CircleShape).background(placeholder)) {
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size).testTag(testTag),
            )
        }
    }
}

/** The email and channel name under an account's name. */
@Composable
private fun Detail(profile: AccountProfile) {
    val detail = listOfNotNull(profile.email, profile.channelHandle).joinToString("  ·  ")
    if (detail.isNotEmpty()) {
        Text(detail, style = MaterialTheme.typography.bodySmall, color = LocalYumaColors.current.textSecondary, maxLines = 1)
    }
}

@Composable
private fun SignedInRow(
    profile: AccountProfile,
    onSignOut: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("account-signed-in"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(profile.thumbnailUrl, 48.dp, "account-avatar")
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                profile.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("account-name"),
            )
            Detail(profile)
            Text(
                stringResource(
                    if (profile.method == SignInMethod.BROWSER) {
                        Res.string.desktop_signed_in_browser
                    } else {
                        Res.string.desktop_signed_in_cookie
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = LocalYumaColors.current.textSecondary,
            )
        }
        OutlinedButton(onClick = onSignOut, modifier = Modifier.testTag("account-sign-out")) {
            Text(stringResource(Res.string.desktop_sign_out))
        }
    }
}

/** What is going on right now, with a way to stop it. */
@Composable
internal fun Progress(
    state: State,
    signIn: SignInController,
    service: SignInService,
) {
    val spotify = service == SignInService.SPOTIFY
    val text =
        when (state) {
            is State.Downloading ->
                stringResource(Res.string.desktop_downloading_browser, sizeText(state.doneBytes), sizeText(state.totalBytes))
            State.Preparing -> stringResource(Res.string.desktop_preparing_browser)
            State.InBrowser -> stringResource(if (spotify) Res.string.desktop_spotify_in_browser else Res.string.desktop_in_browser)
            State.Checking -> stringResource(if (spotify) Res.string.desktop_spotify_checking else Res.string.desktop_checking_account)
            else -> return
        }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("account-progress"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
        if (state is State.Downloading && state.totalBytes > 0) {
            LinearProgressIndicator(progress = { state.doneBytes.toFloat() / state.totalBytes }, modifier = Modifier.fillMaxWidth())
        } else if (state != State.InBrowser) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (state != State.Checking) {
            TextButton(onClick = signIn::cancel, modifier = Modifier.testTag("account-cancel")) {
                Text(stringResource(Res.string.cancel))
            }
        }
    }
}

/** The advanced way: paste a cookie header. The box hides what is typed. */
@Composable
internal fun PasteCookieDialog(
    title: String,
    help: String,
    onSignIn: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var cookie by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(help, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = cookie,
                    onValueChange = { cookie = it },
                    label = { Text(stringResource(Res.string.desktop_cookie)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().reportsTextFocus().testTag("account-cookie-field"),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSignIn(cookie) },
                enabled = cookie.isNotBlank(),
                modifier = Modifier.testTag("dialog-confirm"),
            ) { Text(stringResource(Res.string.desktop_sign_in)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("dialog-cancel")) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}

@Composable
internal fun Description(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = LocalYumaColors.current.textSecondary)
}

private fun problemText(
    problem: SignInProblem,
    service: SignInService,
): StringResource =
    when {
        service != SignInService.SPOTIFY -> problemText(problem)
        problem == SignInProblem.NO_LOGIN_COOKIE -> Res.string.desktop_spotify_no_cookie
        problem == SignInProblem.REFUSED -> Res.string.desktop_spotify_refused
        problem == SignInProblem.NETWORK -> Res.string.desktop_spotify_network
        else -> problemText(problem)
    }

private fun problemText(problem: SignInProblem): StringResource =
    when (problem) {
        SignInProblem.NO_SPACE -> Res.string.desktop_sign_in_no_space
        SignInProblem.DOWNLOAD_FAILED -> Res.string.desktop_sign_in_download_failed
        SignInProblem.BAD_DOWNLOAD -> Res.string.desktop_sign_in_bad_download
        SignInProblem.BROWSER_FAILED -> Res.string.desktop_sign_in_browser_failed
        SignInProblem.RESTART_NEEDED -> Res.string.desktop_sign_in_restart
        SignInProblem.NO_LOGIN_COOKIE -> Res.string.desktop_sign_in_no_cookie
        SignInProblem.NO_ACCOUNT_ID -> Res.string.desktop_sign_in_no_account
        SignInProblem.REFUSED -> Res.string.desktop_sign_in_refused
        SignInProblem.NETWORK -> Res.string.desktop_sign_in_network
        SignInProblem.SAVE_FAILED -> Res.string.desktop_sign_in_save_failed
    }

/** "281 MB" style sizes. */
internal fun sizeText(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    // Free space and a large collection of downloads read better in GB.
    if (mb >= 10 * 1024) return "${(mb / 1024).toLong()} GB"
    return if (mb >= 10) "${mb.toLong()} MB" else "%.1f MB".format(mb)
}

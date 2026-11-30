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
import androidx.compose.ui.unit.dp
import app.yumadesktop.account.AccountProfile
import app.yumadesktop.account.SignInController
import app.yumadesktop.account.SignInController.State
import app.yumadesktop.account.SignInMethod
import app.yumadesktop.account.SignInProblem
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.account
import app.yumadesktop.resources.cancel
import app.yumadesktop.resources.desktop_account_description
import app.yumadesktop.resources.desktop_account_reading
import app.yumadesktop.resources.desktop_browser_download_text
import app.yumadesktop.resources.desktop_browser_download_title
import app.yumadesktop.resources.desktop_checking_account
import app.yumadesktop.resources.desktop_close
import app.yumadesktop.resources.desktop_cookie
import app.yumadesktop.resources.desktop_download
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
import app.yumadesktop.youtube.YouTubeSession
import coil3.compose.AsyncImage
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The "Account" part of Settings: who is signed in, signing in and out (task 4.1). */
@Composable
fun AccountSettings(
    session: YouTubeSession,
    signIn: SignInController,
) {
    LaunchedEffect(session) { runCatching { session.loadAccount() } }
    val account by session.accountState.collectAsState()
    val state by signIn.state.collectAsState()
    var pasting by remember { mutableStateOf(false) }
    var confirmingSignOut by remember { mutableStateOf(false) }

    SettingsSection(stringResource(Res.string.account))
    when (val current = account) {
        AccountState.Unknown -> Description(stringResource(Res.string.desktop_account_reading))
        AccountState.SignedOut -> {
            Description(stringResource(Res.string.desktop_account_description))
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = signIn::signInWithBrowser,
                    enabled = !signIn.isBusy,
                    modifier = Modifier.testTag("account-sign-in"),
                ) { Text(stringResource(Res.string.desktop_sign_in)) }
                TextButton(
                    onClick = { pasting = true },
                    enabled = !signIn.isBusy,
                    modifier = Modifier.testTag("account-paste-cookie"),
                ) { Text(stringResource(Res.string.desktop_paste_cookie)) }
            }
        }
        is AccountState.SignedIn -> SignedInRow(current.profile) { confirmingSignOut = true }
    }
    Progress(state, signIn)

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
                        Text(stringResource(Res.string.desktop_download))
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
                text = { Text(stringResource(problemText(now.problem)), Modifier.testTag("account-problem")) },
                confirmButton = {
                    TextButton(onClick = signIn::cancel, modifier = Modifier.testTag("dialog-confirm")) {
                        Text(stringResource(Res.string.desktop_close))
                    }
                },
            )
        else -> Unit
    }
    if (pasting) {
        PasteCookieDialog(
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
        val placeholder = MaterialTheme.colorScheme.surfaceVariant
        Box(Modifier.size(48.dp).clip(CircleShape).background(placeholder)) {
            if (profile.thumbnailUrl != null) {
                AsyncImage(
                    model = profile.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(48.dp).testTag("account-avatar"),
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                profile.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("account-name"),
            )
            val detail = listOfNotNull(profile.email, profile.channelHandle).joinToString("  ·  ")
            if (detail.isNotEmpty()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = LocalYumaColors.current.textSecondary, maxLines = 1)
            }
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
private fun Progress(
    state: State,
    signIn: SignInController,
) {
    val text =
        when (state) {
            is State.Downloading ->
                stringResource(Res.string.desktop_downloading_browser, sizeText(state.doneBytes), sizeText(state.totalBytes))
            State.Preparing -> stringResource(Res.string.desktop_preparing_browser)
            State.InBrowser -> stringResource(Res.string.desktop_in_browser)
            State.Checking -> stringResource(Res.string.desktop_checking_account)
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
private fun PasteCookieDialog(
    onSignIn: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var cookie by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.desktop_paste_cookie_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(Res.string.desktop_paste_cookie_help), style = MaterialTheme.typography.bodySmall)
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
private fun Description(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = LocalYumaColors.current.textSecondary)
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
    return if (mb >= 10) "${mb.toLong()} MB" else "%.1f MB".format(mb)
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import app.yumadesktop.account.SignInBrowser
import app.yumadesktop.account.SignInService
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_in_browser
import app.yumadesktop.resources.desktop_sign_in_window_title
import app.yumadesktop.resources.desktop_spotify_in_browser
import app.yumadesktop.resources.desktop_spotify_window_title
import app.yumadesktop.resources.yuma_app_icon
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.ui.theme.YumaTheme
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The window with Google's sign-in page. Closing it stops signing in; it also closes by
 * itself once the sign-in is done. [offScreen] keeps it out of sight (check runs only).
 */
@Composable
fun SignInWindow(
    browser: SignInBrowser,
    theme: ThemeSettings,
    onCloseRequest: () -> Unit,
    offScreen: Boolean = false,
    service: SignInService = SignInService.YOUTUBE,
) {
    val spotify = service == SignInService.SPOTIFY
    val state =
        rememberWindowState(
            size = DpSize(520.dp, 760.dp),
            position = if (offScreen) WindowPosition(-3000.dp, -3000.dp) else WindowPosition(Alignment.Center),
        )
    Window(
        onCloseRequest = onCloseRequest,
        title = stringResource(if (spotify) Res.string.desktop_spotify_window_title else Res.string.desktop_sign_in_window_title),
        icon = painterResource(Res.drawable.yuma_app_icon),
        state = state,
    ) {
        YumaTheme(theme) {
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                Text(
                    stringResource(if (spotify) Res.string.desktop_spotify_in_browser else Res.string.desktop_in_browser),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                )
                SwingPanel(factory = { browser.component }, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

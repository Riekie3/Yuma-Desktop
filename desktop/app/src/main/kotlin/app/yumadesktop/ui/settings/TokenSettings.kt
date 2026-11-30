/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_po_token_needs_browser
import app.yumadesktop.resources.desktop_use_visitor_data_description
import app.yumadesktop.resources.desktop_web_client_po_token_description
import app.yumadesktop.resources.po_token_generation
import app.yumadesktop.resources.use_visitor_data
import app.yumadesktop.resources.web_client_po_token
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.UseVisitorDataKey
import app.yumadesktop.settings.WebClientPoTokenEnabledKey
import org.jetbrains.compose.resources.stringResource

/** Upstream's two PoToken switches (task 4.2); both off unless set, as on Android. */
@Composable
internal fun TokenSettings(
    settings: SettingsStore,
    browserInstalled: () -> Boolean,
) {
    SettingsSection(stringResource(Res.string.po_token_generation))
    val installed = remember { browserInstalled() }
    if (!installed) Hint(stringResource(Res.string.desktop_po_token_needs_browser))
    SwitchSetting(
        settings = settings,
        key = WebClientPoTokenEnabledKey,
        default = false,
        title = stringResource(Res.string.web_client_po_token),
        description = stringResource(Res.string.desktop_web_client_po_token_description),
        testTag = "setting-web-po-token",
    )
    SwitchSetting(
        settings = settings,
        key = UseVisitorDataKey,
        default = false,
        title = stringResource(Res.string.use_visitor_data),
        description = stringResource(Res.string.desktop_use_visitor_data_description),
        testTag = "setting-use-visitor-data",
    )
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.APP_NAME
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_licence
import app.yumadesktop.resources.desktop_source_code
import app.yumadesktop.resources.desktop_unofficial
import app.yumadesktop.resources.desktop_version
import org.jetbrains.compose.resources.stringResource

const val SOURCE_URL = "https://github.com/Riekie3/Yuma-Desktop"

/** The version the build wrote into the app; null in tests. */
val appVersion: String? = System.getProperty("yuma.version")

/** Name, version and what this app is. Full credits come with task 5.14. */
@Composable
internal fun AboutSettings(version: String? = appVersion) {
    val links = LocalUriHandler.current
    Text(APP_NAME, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
    if (version != null) {
        Text(stringResource(Res.string.desktop_version, version), modifier = Modifier.testTag("about-version"))
    }
    Text(stringResource(Res.string.desktop_unofficial), modifier = Modifier.padding(top = 12.dp).testTag("about-unofficial"))
    Hint(stringResource(Res.string.desktop_licence))
    OutlinedButton(
        onClick = { links.openUri(SOURCE_URL) },
        modifier = Modifier.padding(top = 12.dp).testTag("about-source"),
    ) { Text(stringResource(Res.string.desktop_source_code)) }
}

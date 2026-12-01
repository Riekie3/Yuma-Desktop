/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_blocked_artists
import app.yumadesktop.resources.content
import app.yumadesktop.resources.desktop_hide_explicit_description
import app.yumadesktop.resources.desktop_hide_video_description
import app.yumadesktop.resources.desktop_no_blocked_artists
import app.yumadesktop.resources.hide_explicit
import app.yumadesktop.resources.hide_video
import app.yumadesktop.resources.content_country
import app.yumadesktop.resources.content_language
import app.yumadesktop.resources.desktop_content_country_description
import app.yumadesktop.resources.desktop_content_language_description
import app.yumadesktop.resources.system_default
import app.yumadesktop.settings.ContentCountryKey
import app.yumadesktop.settings.ContentLanguageKey
import app.yumadesktop.settings.SYSTEM_DEFAULT
import app.yumadesktop.youtube.CountryCodeToName
import app.yumadesktop.youtube.LanguageCodeToName
import app.yumadesktop.resources.unblock_artist
import app.yumadesktop.settings.HideExplicitKey
import app.yumadesktop.settings.HideVideoKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.library.LocalLibrary
import org.jetbrains.compose.resources.stringResource

/** What to leave out: explicit songs, music videos and blocked artists. */
@Composable
internal fun ContentSettings(settings: SettingsStore) {
    SettingsSection(stringResource(Res.string.content))
    val systemName = stringResource(Res.string.system_default)
    PickerSetting(
        settings = settings,
        key = ContentLanguageKey,
        default = SYSTEM_DEFAULT,
        choices = listOf(SYSTEM_DEFAULT to systemName) + LanguageCodeToName.toList(),
        title = stringResource(Res.string.content_language),
        testTag = "setting-content-language",
        description = stringResource(Res.string.desktop_content_language_description),
    )
    PickerSetting(
        settings = settings,
        key = ContentCountryKey,
        default = SYSTEM_DEFAULT,
        choices = listOf(SYSTEM_DEFAULT to systemName) + CountryCodeToName.toList(),
        title = stringResource(Res.string.content_country),
        testTag = "setting-content-country",
        description = stringResource(Res.string.desktop_content_country_description),
    )
    SwitchSetting(
        settings = settings,
        key = HideExplicitKey,
        default = false,
        title = stringResource(Res.string.hide_explicit),
        description = stringResource(Res.string.desktop_hide_explicit_description),
        testTag = "setting-hide-explicit",
    )
    SwitchSetting(
        settings = settings,
        key = HideVideoKey,
        default = false,
        title = stringResource(Res.string.hide_video),
        description = stringResource(Res.string.desktop_hide_video_description),
        testTag = "setting-hide-video",
    )
    BlockedArtists()
}

@Composable
private fun BlockedArtists() {
    val library = LocalLibrary.current ?: return
    val artists by remember(library) { library.artistBlocks.blocked }.collectAsState(null)
    val blocked = artists ?: return

    Text(
        stringResource(Res.string.desktop_blocked_artists),
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
    if (blocked.isEmpty()) Hint(stringResource(Res.string.desktop_no_blocked_artists))
    for (artist in blocked) {
        Row(Modifier.fillMaxWidth().testTag("blocked-artist"), verticalAlignment = Alignment.CenterVertically) {
            Text(artist.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            TextButton(
                onClick = { library.artistBlocks.unblock(artist) },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("unblock-artist"),
            ) {
                Text(stringResource(Res.string.unblock_artist))
            }
        }
    }
}

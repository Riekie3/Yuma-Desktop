/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.player.AudioOptions
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.audio_normalization
import app.yumadesktop.resources.desktop_normalization_description
import app.yumadesktop.resources.desktop_skip_silence_description
import app.yumadesktop.resources.skip_silence
import app.yumadesktop.resources.desktop_playback
import app.yumadesktop.resources.desktop_sponsorblock_description
import app.yumadesktop.resources.sponsor_block_use
import app.yumadesktop.settings.AudioNormalizationKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.SkipSilenceKey
import app.yumadesktop.settings.SponsorBlockEnabledKey
import app.yumadesktop.sponsorblock.SponsorBlockSettings
import org.jetbrains.compose.resources.stringResource

/**
 * The settings made so far (task 5.12 builds the full page). Every change is saved at once
 * and used from then on.
 */
@Composable
fun SettingsScreen(settings: SettingsStore) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("settings-list").padding(horizontal = 24.dp),
    ) {
        Column(Modifier.widthIn(max = 640.dp)) {
            SettingsSection(stringResource(Res.string.desktop_playback))
            SwitchSetting(
                settings = settings,
                key = AudioNormalizationKey,
                default = AudioOptions().normalize,
                title = stringResource(Res.string.audio_normalization),
                description = stringResource(Res.string.desktop_normalization_description),
                testTag = "setting-normalization",
            )
            SwitchSetting(
                settings = settings,
                key = SkipSilenceKey,
                default = AudioOptions().skipSilence,
                title = stringResource(Res.string.skip_silence),
                description = stringResource(Res.string.desktop_skip_silence_description),
                testTag = "setting-skip-silence",
            )
            SwitchSetting(
                settings = settings,
                key = SponsorBlockEnabledKey,
                default = SponsorBlockSettings.Default.enabled,
                title = stringResource(Res.string.sponsor_block_use),
                description = stringResource(Res.string.desktop_sponsorblock_description),
                testTag = "setting-sponsorblock",
            )
        }
    }
}

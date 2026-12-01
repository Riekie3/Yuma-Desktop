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
import app.yumadesktop.account.SignInController
import app.yumadesktop.player.AudioOptions
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.audio_normalization
import app.yumadesktop.resources.audio_quality
import app.yumadesktop.resources.audio_quality_auto
import app.yumadesktop.resources.auto_skip_next_on_error
import app.yumadesktop.resources.desktop_auto_skip_description
import app.yumadesktop.resources.desktop_low_data_description
import app.yumadesktop.resources.desktop_normalization_description
import app.yumadesktop.resources.desktop_pause_history_description
import app.yumadesktop.resources.settings_playback_title
import app.yumadesktop.resources.desktop_quality_description
import app.yumadesktop.resources.desktop_quality_high
import app.yumadesktop.resources.desktop_quality_low
import app.yumadesktop.resources.desktop_quality_low_data
import app.yumadesktop.resources.desktop_skip_silence_description
import app.yumadesktop.resources.desktop_sponsorblock_description
import app.yumadesktop.resources.listen_history
import app.yumadesktop.resources.low_data_mode_title
import app.yumadesktop.resources.pause_listen_history
import app.yumadesktop.resources.persistent_queue
import app.yumadesktop.resources.persistent_queue_desc
import app.yumadesktop.resources.skip_silence
import app.yumadesktop.resources.sponsor_block_use
import app.yumadesktop.settings.AudioNormalizationKey
import app.yumadesktop.settings.AutoSkipNextOnErrorKey
import app.yumadesktop.settings.LowDataModeKey
import app.yumadesktop.settings.PauseListenHistoryKey
import app.yumadesktop.settings.PersistentQueueKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.SkipSilenceKey
import app.yumadesktop.settings.SponsorBlockEnabledKey
import app.yumadesktop.sponsorblock.SponsorBlockSettings
import app.yumadesktop.sync.SyncController
import app.yumadesktop.stream.AudioQuality
import app.yumadesktop.stream.AudioQualityKey
import app.yumadesktop.youtube.YouTubeSession
import org.jetbrains.compose.resources.stringResource

/**
 * The settings made so far (task 5.12 builds the full page). Every change is saved at once
 * and used from then on.
 */
@Composable
fun SettingsScreen(
    settings: SettingsStore,
    youTube: YouTubeSession? = null,
    signIn: SignInController? = null,
    sync: SyncController? = null,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("settings-list").padding(horizontal = 24.dp),
    ) {
        Column(Modifier.widthIn(max = 640.dp)) {
            if (youTube != null && signIn != null) {
                AccountSettings(youTube, signIn, sync)
                TokenSettings(settings) { signIn.browserInstalled }
            }
            AppearanceSettings(settings)
            SettingsSection(stringResource(Res.string.settings_playback_title))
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
            SwitchSetting(
                settings = settings,
                key = AutoSkipNextOnErrorKey,
                default = true,
                title = stringResource(Res.string.auto_skip_next_on_error),
                description = stringResource(Res.string.desktop_auto_skip_description),
                testTag = "setting-auto-skip",
            )
            SwitchSetting(
                settings = settings,
                key = PersistentQueueKey,
                default = true,
                title = stringResource(Res.string.persistent_queue),
                description = stringResource(Res.string.persistent_queue_desc),
                testTag = "setting-persistent-queue",
            )
            QualitySettings(settings)
            ContentSettings(settings)
            SettingsSection(stringResource(Res.string.listen_history))
            SwitchSetting(
                settings = settings,
                key = PauseListenHistoryKey,
                default = false,
                title = stringResource(Res.string.pause_listen_history),
                description = stringResource(Res.string.desktop_pause_history_description),
                testTag = "setting-pause-history",
            )
            NetworkSettings(settings)
        }
    }
}

@Composable
private fun QualitySettings(settings: SettingsStore) {
    val lowData = settings.savedValue(LowDataModeKey, false) == true
    ChoiceSetting(
        settings = settings,
        key = AudioQualityKey,
        default = AudioQuality.AUTO.name,
        choices =
            listOf(
                AudioQuality.AUTO.name to stringResource(Res.string.audio_quality_auto),
                AudioQuality.HIGH.name to stringResource(Res.string.desktop_quality_high),
                AudioQuality.LOW.name to stringResource(Res.string.desktop_quality_low),
            ),
        title = stringResource(Res.string.audio_quality),
        description =
            stringResource(
                if (lowData) Res.string.desktop_quality_low_data else Res.string.desktop_quality_description,
            ),
        testTag = "setting-quality",
        enabled = !lowData,
    )
    SwitchSetting(
        settings = settings,
        key = LowDataModeKey,
        default = false,
        title = stringResource(Res.string.low_data_mode_title),
        description = stringResource(Res.string.desktop_low_data_description),
        testTag = "setting-low-data",
    )
}

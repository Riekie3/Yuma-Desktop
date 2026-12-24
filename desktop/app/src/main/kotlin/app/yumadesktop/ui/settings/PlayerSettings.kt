/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.player.AudioOptions
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.audio_normalization
import app.yumadesktop.resources.audio_quality
import app.yumadesktop.resources.audio_quality_auto
import app.yumadesktop.resources.auto_skip_next_on_error
import app.yumadesktop.resources.clear_search_history
import app.yumadesktop.resources.clear_search_history_confirm
import app.yumadesktop.resources.desktop_auto_skip_description
import app.yumadesktop.resources.desktop_low_data_description
import app.yumadesktop.resources.desktop_normalization_description
import app.yumadesktop.resources.desktop_pause_history_description
import app.yumadesktop.resources.desktop_pause_search_description
import app.yumadesktop.resources.desktop_quality_description
import app.yumadesktop.resources.desktop_quality_high
import app.yumadesktop.resources.desktop_quality_low
import app.yumadesktop.resources.desktop_quality_low_data
import app.yumadesktop.resources.desktop_search_history_cleared
import app.yumadesktop.resources.desktop_skip_silence_description
import app.yumadesktop.resources.desktop_sponsorblock_description
import app.yumadesktop.resources.desktop_sponsorblock_none
import app.yumadesktop.resources.desktop_sponsorblock_url_invalid
import app.yumadesktop.resources.history_duration
import app.yumadesktop.resources.history_duration_desc
import app.yumadesktop.resources.dark_theme_off
import app.yumadesktop.resources.desktop_crossfade
import app.yumadesktop.resources.desktop_crossfade_description
import app.yumadesktop.resources.desktop_endless
import app.yumadesktop.resources.desktop_endless_description
import app.yumadesktop.resources.history_duration_seconds
import app.yumadesktop.resources.listen_history
import app.yumadesktop.resources.low_data_mode_title
import app.yumadesktop.resources.pause_listen_history
import app.yumadesktop.resources.pause_search_history
import app.yumadesktop.resources.persistent_queue
import app.yumadesktop.resources.persistent_queue_desc
import app.yumadesktop.resources.search_history
import app.yumadesktop.resources.settings_playback_title
import app.yumadesktop.resources.skip_silence
import app.yumadesktop.resources.sponsor_block_api_url
import app.yumadesktop.resources.sponsor_block_categories
import app.yumadesktop.resources.sponsor_block_fillers
import app.yumadesktop.resources.sponsor_block_group
import app.yumadesktop.resources.sponsor_block_hooks
import app.yumadesktop.resources.sponsor_block_intro
import app.yumadesktop.resources.sponsor_block_music_off_topic
import app.yumadesktop.resources.sponsor_block_outro
import app.yumadesktop.resources.sponsor_block_previews
import app.yumadesktop.resources.sponsor_block_self_promotions
import app.yumadesktop.resources.sponsor_block_sponsors
import app.yumadesktop.resources.sponsor_block_subscription_reminders
import app.yumadesktop.resources.sponsor_block_use
import app.yumadesktop.search.SearchHistory
import app.yumadesktop.settings.AudioNormalizationKey
import app.yumadesktop.settings.AutoLoadMoreKey
import app.yumadesktop.settings.AutoSkipNextOnErrorKey
import app.yumadesktop.settings.CrossfadeSecondsKey
import app.yumadesktop.settings.HistoryDurationKey
import app.yumadesktop.settings.LowDataModeKey
import app.yumadesktop.settings.PauseListenHistoryKey
import app.yumadesktop.settings.PauseSearchHistoryKey
import app.yumadesktop.settings.PersistentQueueKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.SkipSilenceKey
import app.yumadesktop.settings.SponsorBlockApiUrlKey
import app.yumadesktop.settings.SponsorBlockCategoriesKey
import app.yumadesktop.settings.SponsorBlockEnabledKey
import app.yumadesktop.sponsorblock.DEFAULT_SPONSOR_BLOCK_API_URL
import app.yumadesktop.sponsorblock.SponsorBlockCategory
import app.yumadesktop.sponsorblock.SponsorBlockSettings
import app.yumadesktop.sponsorblock.normalizeSponsorBlockApiUrl
import app.yumadesktop.sponsorblock.sponsorBlockSettings
import app.yumadesktop.stream.AudioQuality
import app.yumadesktop.stream.AudioQualityKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The choices for how long a song must play to count, in seconds. */
private val HistorySeconds = listOf(5, 15, 30, 45, 60)

/** Playback, sound quality, SponsorBlock, and what is remembered. */
@Composable
internal fun PlayerSettings(settings: SettingsStore) {
    SettingsSection(stringResource(Res.string.settings_playback_title))
    QualitySettings(settings)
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
    CrossfadeSetting(settings)
    SwitchSetting(
        settings = settings,
        key = AutoLoadMoreKey,
        default = true,
        title = stringResource(Res.string.desktop_endless),
        description = stringResource(Res.string.desktop_endless_description),
        testTag = "setting-endless",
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
    SponsorBlockSettingsGroup(settings)
    HistorySettingsGroup(settings)
}

/** Crossfade length: off, or a few seconds (task 10.2). */
@Composable
private fun CrossfadeSetting(settings: SettingsStore) {
    val scope = rememberCoroutineScope()
    val seconds = settings.savedValue(CrossfadeSecondsKey, 0)
    ChipRow(
        title = stringResource(Res.string.desktop_crossfade),
        choices =
            CrossfadeChoices.map {
                it.toString() to if (it == 0) stringResource(Res.string.dark_theme_off) else stringResource(Res.string.history_duration_seconds, it.toString())
            },
        selected = seconds?.toString(),
        testTag = "setting-crossfade",
        description = stringResource(Res.string.desktop_crossfade_description),
    ) { chosen -> scope.launch { settings.set(CrossfadeSecondsKey, chosen.toInt()) } }
}

private val CrossfadeChoices = listOf(0, 3, 5, 8, 12)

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

private fun categoryName(category: SponsorBlockCategory): StringResource =
    when (category) {
        SponsorBlockCategory.MUSIC_OFF_TOPIC -> Res.string.sponsor_block_music_off_topic
        SponsorBlockCategory.SPONSOR -> Res.string.sponsor_block_sponsors
        SponsorBlockCategory.INTRO -> Res.string.sponsor_block_intro
        SponsorBlockCategory.OUTRO -> Res.string.sponsor_block_outro
        SponsorBlockCategory.SELF_PROMOTION -> Res.string.sponsor_block_self_promotions
        SponsorBlockCategory.PREVIEW -> Res.string.sponsor_block_previews
        SponsorBlockCategory.FILLER -> Res.string.sponsor_block_fillers
        SponsorBlockCategory.INTERACTION -> Res.string.sponsor_block_subscription_reminders
        SponsorBlockCategory.HOOK -> Res.string.sponsor_block_hooks
    }

/** SponsorBlock on or off, which kinds of parts to jump over, and which server to ask. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SponsorBlockSettingsGroup(settings: SettingsStore) {
    SettingsSection(stringResource(Res.string.sponsor_block_group))
    SwitchSetting(
        settings = settings,
        key = SponsorBlockEnabledKey,
        default = SponsorBlockSettings.Default.enabled,
        title = stringResource(Res.string.sponsor_block_use),
        description = stringResource(Res.string.desktop_sponsorblock_description),
        testTag = "setting-sponsorblock",
    )
    val saved by remember(settings) { settings.sponsorBlockSettings() }.collectAsState(null)
    val current = saved ?: return
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag("setting-categories")) {
        SettingTexts(
            stringResource(Res.string.sponsor_block_categories),
            if (current.categories.isEmpty()) stringResource(Res.string.desktop_sponsorblock_none) else null,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            for (category in SponsorBlockCategory.entries) {
                FilterChip(
                    selected = category in current.categories,
                    enabled = current.enabled,
                    onClick = {
                        scope.launch {
                            settings.edit { preferences ->
                                val chosen =
                                    preferences[SponsorBlockCategoriesKey]
                                        ?: SponsorBlockSettings.Default.categories.map { it.apiValue }.toSet()
                                preferences[SponsorBlockCategoriesKey] =
                                    if (category.apiValue in chosen) {
                                        chosen - category.apiValue
                                    } else {
                                        chosen + category.apiValue
                                    }
                            }
                        }
                    },
                    label = { Text(stringResource(categoryName(category))) },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("category-${category.apiValue}"),
                )
            }
        }
    }
    SponsorBlockServer(settings, current.enabled)
}

/** The server's address, saved as it is typed once it is a usable https address. */
@Composable
private fun SponsorBlockServer(
    settings: SettingsStore,
    enabled: Boolean,
) {
    var typed by remember(settings) { mutableStateOf<String?>(null) }
    LaunchedEffect(settings) {
        typed = settings.data.first()[SponsorBlockApiUrlKey] ?: DEFAULT_SPONSOR_BLOCK_API_URL
    }
    val text = typed ?: return
    if (!enabled) return
    val scope = rememberCoroutineScope()
    Field(text, stringResource(Res.string.sponsor_block_api_url), "setting-sponsorblock-url", Modifier.fillMaxWidth()) { next ->
        typed = next
        val usable = normalizeSponsorBlockApiUrl(next) ?: return@Field
        scope.launch {
            // The usual address is not saved, so a later change of the default reaches everyone.
            settings.set(SponsorBlockApiUrlKey, usable.takeIf { it != DEFAULT_SPONSOR_BLOCK_API_URL })
        }
    }
    if (normalizeSponsorBlockApiUrl(text) == null) Hint(stringResource(Res.string.desktop_sponsorblock_url_invalid))
}

/** Listening history and search history: what is saved. */
@Composable
private fun HistorySettingsGroup(settings: SettingsStore) {
    val scope = rememberCoroutineScope()
    SettingsSection(stringResource(Res.string.listen_history))
    SwitchSetting(
        settings = settings,
        key = PauseListenHistoryKey,
        default = false,
        title = stringResource(Res.string.pause_listen_history),
        description = stringResource(Res.string.desktop_pause_history_description),
        testTag = "setting-pause-history",
    )
    val seconds = settings.savedValue(HistoryDurationKey, 30)
    ChipRow(
        title = stringResource(Res.string.history_duration),
        choices = HistorySeconds.map { it.toString() to stringResource(Res.string.history_duration_seconds, it.toString()) },
        selected = seconds?.toString(),
        testTag = "setting-history-duration",
        description = stringResource(Res.string.history_duration_desc),
    ) { chosen -> scope.launch { settings.set(HistoryDurationKey, chosen.toInt()) } }

    SettingsSection(stringResource(Res.string.search_history))
    SwitchSetting(
        settings = settings,
        key = PauseSearchHistoryKey,
        default = false,
        title = stringResource(Res.string.pause_search_history),
        description = stringResource(Res.string.desktop_pause_search_description),
        testTag = "setting-pause-search",
    )
    val history = remember(settings) { SearchHistory(settings) }
    val entries by remember(history) { history.entries }.collectAsState(emptyList())
    var confirming by remember { mutableStateOf(false) }
    OutlinedButton(
        onClick = { confirming = true },
        enabled = entries.isNotEmpty(),
        modifier = Modifier.testTag("clear-search-history"),
    ) { Text(stringResource(Res.string.clear_search_history)) }
    if (entries.isEmpty()) Hint(stringResource(Res.string.desktop_search_history_cleared))
    if (confirming) {
        app.yumadesktop.ui.library.ConfirmDialog(
            text = stringResource(Res.string.clear_search_history_confirm),
            confirm = stringResource(Res.string.clear_search_history),
            onConfirm = { scope.launch { history.clear() } },
            onDismiss = { confirming = false },
        )
    }
}

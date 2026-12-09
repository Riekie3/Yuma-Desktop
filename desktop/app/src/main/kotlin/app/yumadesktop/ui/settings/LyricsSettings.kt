/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import app.yumadesktop.lyrics.language.translatorLanguages
import app.yumadesktop.lyrics.provider
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.arrow_downward
import app.yumadesktop.resources.arrow_upward
import app.yumadesktop.resources.desktop_karaoke_strip
import app.yumadesktop.resources.desktop_karaoke_strip_description
import app.yumadesktop.resources.desktop_lyrics_order_description
import app.yumadesktop.resources.desktop_move_down
import app.yumadesktop.resources.desktop_move_up
import app.yumadesktop.resources.desktop_preload_queue_lyrics_description
import app.yumadesktop.resources.desktop_translate_into
import app.yumadesktop.resources.desktop_translate_lyrics_description
import app.yumadesktop.resources.lyrics
import app.yumadesktop.resources.lyrics_provider
import app.yumadesktop.resources.lyrics_romanize_chinese
import app.yumadesktop.resources.lyrics_romanize_hindi
import app.yumadesktop.resources.lyrics_romanize_japanese
import app.yumadesktop.resources.lyrics_romanize_korean
import app.yumadesktop.resources.lyrics_romanize_other_languages
import app.yumadesktop.resources.preload_queue_lyrics
import app.yumadesktop.resources.queue
import app.yumadesktop.resources.queue_lyrics_preload_count
import app.yumadesktop.resources.romanization
import app.yumadesktop.resources.system_default
import app.yumadesktop.resources.translate
import app.yumadesktop.resources.translate_lyrics
import app.yumadesktop.settings.DefaultQueueLyricsPreloadCount
import app.yumadesktop.settings.LyricsProviderOrderKey
import app.yumadesktop.settings.LyricsRomanizeChineseKey
import app.yumadesktop.settings.LyricsRomanizeHindiKey
import app.yumadesktop.settings.LyricsRomanizeJapaneseKey
import app.yumadesktop.settings.LyricsRomanizeKoreanKey
import app.yumadesktop.settings.LyricsRomanizeOtherLanguagesKey
import app.yumadesktop.settings.MaxQueueLyricsPreloadCount
import app.yumadesktop.settings.PreferredLyricsProvider
import app.yumadesktop.settings.PreloadQueueLyricsEnabledKey
import app.yumadesktop.settings.QueueLyricsPreloadCountKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.KaraokeStripKey
import app.yumadesktop.settings.TranslateLyricsKey
import app.yumadesktop.settings.TranslatorTargetLangKey
import app.yumadesktop.settings.deserializeLyricsProviderOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Lyrics: which places are asked and in what order (task 6.1). */
@Composable
internal fun LyricsSettings(settings: SettingsStore) {
    KaraokeStripSetting(settings)
    LyricsProviders(settings)
    Romanization(settings)
    Translation(settings)
    QueueLyrics(settings)
}

@Composable
private fun KaraokeStripSetting(settings: SettingsStore) {
    SettingsSection(stringResource(Res.string.lyrics))
    SwitchSetting(
        settings = settings,
        key = KaraokeStripKey,
        default = true,
        title = stringResource(Res.string.desktop_karaoke_strip),
        description = stringResource(Res.string.desktop_karaoke_strip_description),
        testTag = "lyrics-karaoke-strip",
    )
}

@Composable
private fun Translation(settings: SettingsStore) {
    SettingsSection(stringResource(Res.string.translate))
    SwitchSetting(
        settings = settings,
        key = TranslateLyricsKey,
        default = false,
        title = stringResource(Res.string.translate_lyrics),
        description = stringResource(Res.string.desktop_translate_lyrics_description),
        testTag = "lyrics-translate-setting",
    )
    val system = stringResource(Res.string.system_default)
    val languages by
        produceState(emptyList<Pair<String, String>>()) { value = withContext(Dispatchers.IO) { translatorLanguages() } }
    PickerSetting(
        settings = settings,
        key = TranslatorTargetLangKey,
        default = "",
        choices = listOf("" to system) + languages,
        title = stringResource(Res.string.desktop_translate_into),
        testTag = "lyrics-translate-language",
    )
}

@Composable
private fun Romanization(settings: SettingsStore) {
    SettingsSection(stringResource(Res.string.romanization))
    listOf(
        Triple(LyricsRomanizeJapaneseKey, Res.string.lyrics_romanize_japanese, "japanese"),
        Triple(LyricsRomanizeKoreanKey, Res.string.lyrics_romanize_korean, "korean"),
        Triple(LyricsRomanizeChineseKey, Res.string.lyrics_romanize_chinese, "chinese"),
        Triple(LyricsRomanizeHindiKey, Res.string.lyrics_romanize_hindi, "hindi"),
        Triple(LyricsRomanizeOtherLanguagesKey, Res.string.lyrics_romanize_other_languages, "other"),
    ).forEach { (key, title, tag) ->
        SwitchSetting(
            settings = settings,
            key = key,
            default = true,
            title = stringResource(title),
            description = null,
            testTag = "lyrics-romanize-$tag",
        )
    }
}

@Composable
private fun QueueLyrics(settings: SettingsStore) {
    SettingsSection(stringResource(Res.string.queue))
    SwitchSetting(
        settings = settings,
        key = PreloadQueueLyricsEnabledKey,
        default = true,
        title = stringResource(Res.string.preload_queue_lyrics),
        description = stringResource(Res.string.desktop_preload_queue_lyrics_description),
        testTag = "lyrics-preload",
    )
    if (settings.savedValue(PreloadQueueLyricsEnabledKey, true) != true) return
    val saved = settings.savedValue(QueueLyricsPreloadCountKey, DefaultQueueLyricsPreloadCount)
    val scope = rememberCoroutineScope()
    ChipRow(
        title = stringResource(Res.string.queue_lyrics_preload_count),
        choices = (1..MaxQueueLyricsPreloadCount).map { "$it" to "$it" },
        selected = saved?.toString(),
        testTag = "lyrics-preload-count",
    ) { chosen -> scope.launch { settings.set(QueueLyricsPreloadCountKey, chosen.toInt()) } }
}

@Composable
private fun LyricsProviders(settings: SettingsStore) {
    SettingsSection(stringResource(Res.string.lyrics_provider))
    Hint(stringResource(Res.string.desktop_lyrics_order_description))
    val saved =
        remember(settings) { settings.data.map { deserializeLyricsProviderOrder(it[LyricsProviderOrderKey]) } }
            .collectAsState(null)
    val order = saved.value ?: return
    val scope = rememberCoroutineScope()

    // Moved from the order as saved at that moment, so two quick clicks do not undo each other.
    fun move(
        choice: PreferredLyricsProvider,
        by: Int,
    ) {
        scope.launch {
            settings.edit { preferences ->
                val now = deserializeLyricsProviderOrder(preferences[LyricsProviderOrderKey]).toMutableList()
                val from = now.indexOf(choice)
                val to = (from + by).coerceIn(0, now.lastIndex)
                now.add(to, now.removeAt(from))
                preferences[LyricsProviderOrderKey] = now.joinToString(",") { it.name }
            }
        }
    }

    order.forEachIndexed { index, choice ->
        val provider = remember(choice) { choice.provider() }
        val key = provider.enabledKey ?: return@forEachIndexed
        Row(Modifier.fillMaxWidth().testTag("lyrics-provider-row"), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                SwitchSetting(
                    settings = settings,
                    key = key,
                    default = true,
                    title = provider.name,
                    description = null,
                    testTag = "lyrics-provider-${choice.name}",
                )
            }
            MoveButton(up = true, enabled = index > 0, testTag = "lyrics-up-${choice.name}") { move(choice, -1) }
            MoveButton(up = false, enabled = index < order.lastIndex, testTag = "lyrics-down-${choice.name}") { move(choice, 1) }
        }
    }
}

@Composable
private fun MoveButton(
    up: Boolean,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag(testTag)) {
        Icon(
            painterResource(if (up) Res.drawable.arrow_upward else Res.drawable.arrow_downward),
            contentDescription = stringResource(if (up) Res.string.desktop_move_up else Res.string.desktop_move_down),
        )
    }
}

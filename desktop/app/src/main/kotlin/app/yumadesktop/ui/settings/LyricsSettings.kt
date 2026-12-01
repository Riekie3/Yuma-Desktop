/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Box
import app.yumadesktop.lyrics.provider
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.arrow_downward
import app.yumadesktop.resources.arrow_upward
import app.yumadesktop.resources.desktop_lyrics_order_description
import app.yumadesktop.resources.desktop_move_down
import app.yumadesktop.resources.desktop_move_up
import app.yumadesktop.resources.lyrics_provider
import app.yumadesktop.settings.LyricsProviderOrderKey
import app.yumadesktop.settings.PreferredLyricsProvider
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.deserializeLyricsProviderOrder
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Lyrics: which places are asked and in what order (task 6.1). */
@Composable
internal fun LyricsSettings(settings: SettingsStore) {
    LyricsProviders(settings)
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

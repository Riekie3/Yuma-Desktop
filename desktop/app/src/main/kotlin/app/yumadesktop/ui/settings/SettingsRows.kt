/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.theme.LocalYumaColors
import kotlinx.coroutines.launch

/** The saved value of [key], or [default]; null until it has been read. */
@Composable
internal fun <T> SettingsStore.savedValue(
    key: Preferences.Key<T>,
    default: T,
): T? {
    val value by remember(this, key) { observe(key, default) }.collectAsState(null)
    return value
}

@Composable
internal fun SettingsSection(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    )
}

@Composable
internal fun SettingTexts(
    title: String,
    description: String?,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (description != null) {
            Text(description, style = MaterialTheme.typography.bodySmall, color = LocalYumaColors.current.textSecondary)
        }
    }
}

/** One of a few [choices] (saved value to shown name), as a row of chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChoiceSetting(
    settings: SettingsStore,
    key: Preferences.Key<String>,
    default: String,
    choices: List<Pair<String, String>>,
    title: String,
    description: String?,
    testTag: String,
    enabled: Boolean = true,
) {
    val saved = settings.savedValue(key, default)
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag(testTag)) {
        SettingTexts(title, description)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            for ((value, name) in choices) {
                FilterChip(
                    selected = value == saved,
                    enabled = enabled && saved != null,
                    onClick = { scope.launch { settings.set(key, value) } },
                    label = { Text(name) },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("$testTag-$value"),
                )
            }
        }
    }
}

/** An on/off setting. The whole row can be clicked. */
@Composable
internal fun SwitchSetting(
    settings: SettingsStore,
    key: Preferences.Key<Boolean>,
    default: Boolean,
    title: String,
    description: String?,
    testTag: String,
) {
    val on = settings.savedValue(key, default)
    val scope = rememberCoroutineScope()
    Row(
        Modifier
            .fillMaxWidth()
            .pointerHoverIcon(PointerIcon.Hand)
            .toggleable(value = on ?: default, enabled = on != null, role = Role.Switch) { chosen ->
                scope.launch { settings.set(key, chosen) }
            }.testTag(testTag)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SettingTexts(title, description, Modifier.weight(1f))
        Switch(checked = on ?: default, onCheckedChange = null, enabled = on != null)
    }
}

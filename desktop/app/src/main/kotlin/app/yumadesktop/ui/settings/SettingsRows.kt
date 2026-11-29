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
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.shell.reportsTextFocus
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
    ChipRow(title, choices, saved, testTag, description, enabled) { scope.launch { settings.set(key, it) } }
}

/** A title with one chip per choice; [selected] is lit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChipRow(
    title: String,
    choices: List<Pair<String, String>>,
    selected: String?,
    testTag: String,
    description: String? = null,
    enabled: Boolean = true,
    onSelect: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag(testTag)) {
        SettingTexts(title, description)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            for ((value, name) in choices) {
                FilterChip(
                    selected = value == selected,
                    enabled = enabled && selected != null,
                    onClick = { onSelect(value) },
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
    ToggleRow(on ?: default, title, description, testTag, enabled = on != null) { chosen ->
        scope.launch { settings.set(key, chosen) }
    }
}

/** A title with a switch; clicking anywhere on the row flips it. */
@Composable
internal fun ToggleRow(
    checked: Boolean,
    title: String,
    description: String?,
    testTag: String,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .pointerHoverIcon(PointerIcon.Hand)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .testTag(testTag)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SettingTexts(title, description, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
internal fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = LocalYumaColors.current.textSecondary)
}

/** A one-line text box. [secret] hides what is typed. */
@Composable
internal fun Field(
    value: String,
    label: String,
    testTag: String,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, maxLines = 1) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = modifier.reportsTextFocus().testTag(testTag),
    )
}

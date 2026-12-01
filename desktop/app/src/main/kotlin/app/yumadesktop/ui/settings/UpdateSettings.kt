/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_update_available
import app.yumadesktop.resources.desktop_update_check
import app.yumadesktop.resources.desktop_update_check_description
import app.yumadesktop.resources.desktop_update_check_now
import app.yumadesktop.resources.desktop_update_failed
import app.yumadesktop.resources.desktop_update_title
import app.yumadesktop.resources.desktop_update_up_to_date
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.UpdateCheckEnabledKey
import app.yumadesktop.update.UpdateCheck
import app.yumadesktop.update.UpdateChecker
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** About > Updates (task 7.5): the once-a-day check can be switched off, or run right now. */
@Composable
internal fun UpdateSettings(
    settings: SettingsStore,
    updates: UpdateChecker,
) {
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<UpdateCheck?>(null) }
    var checking by remember { mutableStateOf(false) }

    SettingsSection(stringResource(Res.string.desktop_update_title))
    SwitchSetting(
        settings,
        UpdateCheckEnabledKey,
        default = true,
        title = stringResource(Res.string.desktop_update_check),
        description = stringResource(Res.string.desktop_update_check_description),
        testTag = "setting-update-check",
    )
    Row(
        Modifier.padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedButton(
            onClick = {
                checking = true
                scope.launch {
                    result = updates.checkNow()
                    checking = false
                }
            },
            enabled = !checking,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("update-check-now"),
        ) { Text(stringResource(Res.string.desktop_update_check_now)) }
        val text =
            when (val found = result) {
                is UpdateCheck.Newer -> stringResource(Res.string.desktop_update_available, found.release.version)
                UpdateCheck.UpToDate -> stringResource(Res.string.desktop_update_up_to_date)
                UpdateCheck.Failed -> stringResource(Res.string.desktop_update_failed)
                null -> null
            }
        if (text != null) Text(text, modifier = Modifier.testTag("update-check-result"))
    }
}

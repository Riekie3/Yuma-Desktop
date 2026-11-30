/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.datastore.preferences.core.Preferences
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.arrow_downward
import app.yumadesktop.resources.arrow_upward
import app.yumadesktop.resources.check
import app.yumadesktop.resources.desktop_reverse_order
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** How a list is sorted. */
data class SortChoice<T : Enum<T>>(
    val type: T,
    val descending: Boolean,
)

/**
 * The sort of one list, saved in the settings under Android's keys. Null until it has been read,
 * so a list is not shown in one order and then another.
 */
@Composable
inline fun <reified T : Enum<T>> SettingsStore.savedSort(
    typeKey: Preferences.Key<String>,
    descendingKey: Preferences.Key<Boolean>,
    default: T,
): SortChoice<T>? {
    val choices = enumValues<T>()
    val flow =
        remember(this, typeKey) {
            data.map { saved ->
                SortChoice(
                    choices.firstOrNull { it.name == saved[typeKey] } ?: default,
                    saved[descendingKey] ?: true,
                )
            }
        }
    val value by flow.collectAsState(null)
    return value
}

/** "Sort by …" with a drop-down of [options], and an arrow that turns the order around. */
@Composable
fun <T : Enum<T>> SortControl(
    settings: SettingsStore,
    typeKey: Preferences.Key<String>,
    descendingKey: Preferences.Key<Boolean>,
    sort: SortChoice<T>,
    options: List<Pair<T, String>>,
) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Box {
            TextButton(onClick = { open = true }, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("sort-by")) {
                Text(options.firstOrNull { it.first == sort.type }?.second ?: options.first().second)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for ((type, name) in options) {
                    DropdownMenuItem(
                        text = { Text(name) },
                        leadingIcon = {
                            if (type == sort.type) Icon(painterResource(Res.drawable.check), null, Modifier.size(18.dp))
                        },
                        onClick = {
                            open = false
                            scope.launch { settings.set(typeKey, type.name) }
                        },
                        modifier = Modifier.testTag("sort-${type.name}"),
                    )
                }
            }
        }
        HeaderIcon(
            if (sort.descending) Res.drawable.arrow_downward else Res.drawable.arrow_upward,
            stringResource(Res.string.desktop_reverse_order),
            "sort-direction",
        ) {
            scope.launch { settings.set(descendingKey, !sort.descending) }
        }
    }
}

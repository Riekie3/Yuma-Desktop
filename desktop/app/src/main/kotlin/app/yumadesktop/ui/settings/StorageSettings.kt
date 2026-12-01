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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.clear_image_cache
import app.yumadesktop.resources.clear_image_cache_dialog
import app.yumadesktop.resources.desktop_cache_after_restart
import app.yumadesktop.resources.desktop_cache_used
import app.yumadesktop.resources.desktop_data_folder
import app.yumadesktop.resources.desktop_data_folder_description
import app.yumadesktop.resources.desktop_open_folder
import app.yumadesktop.resources.image_cache
import app.yumadesktop.resources.max_image_cache_size
import app.yumadesktop.settings.MaxImageCacheSizeKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.images.IMAGE_DISK_CACHE_BYTES
import app.yumadesktop.ui.images.ImageCacheSizesMb
import app.yumadesktop.ui.images.imageCacheBytes
import app.yumadesktop.ui.library.ConfirmDialog
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** The picture cache (how much it holds, its limit, clearing it) and the data folder. */
@Composable
internal fun StorageSettings(
    settings: SettingsStore,
    storage: AppStorage,
) {
    val scope = rememberCoroutineScope()
    var cache by remember(storage) { mutableStateOf<PictureCache?>(null) }
    var confirming by remember { mutableStateOf(false) }
    LaunchedEffect(storage) { cache = storage.pictures() }

    SettingsSection(stringResource(Res.string.image_cache))
    cache?.let {
        Text(
            stringResource(Res.string.desktop_cache_used, sizeText(it.usedBytes), sizeText(it.limitBytes)),
            modifier = Modifier.padding(vertical = 4.dp).testTag("cache-used"),
        )
    }
    val usual = (IMAGE_DISK_CACHE_BYTES / (1024 * 1024)).toInt()
    val saved = settings.savedValue(MaxImageCacheSizeKey, usual)
    ChipRow(
        title = stringResource(Res.string.max_image_cache_size),
        choices = ImageCacheSizesMb.map { it.toString() to sizeText(it * 1024L * 1024) },
        selected = saved?.toString(),
        testTag = "setting-image-cache",
        // The limit is read when the app starts.
        description =
            if (saved != null && cache != null && imageCacheBytes(saved) != cache?.limitBytes) {
                stringResource(Res.string.desktop_cache_after_restart)
            } else {
                null
            },
    ) { chosen -> scope.launch { settings.set(MaxImageCacheSizeKey, chosen.toInt()) } }
    OutlinedButton(
        onClick = { confirming = true },
        modifier = Modifier.testTag("cache-clear"),
    ) { Text(stringResource(Res.string.clear_image_cache)) }

    SettingsSection(stringResource(Res.string.desktop_data_folder))
    Hint(stringResource(Res.string.desktop_data_folder_description))
    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { scope.launch { storage.openDataFolder() } },
            modifier = Modifier.testTag("open-data-folder"),
        ) { Text(stringResource(Res.string.desktop_open_folder)) }
    }
    Text(storage.dataFolder.path, modifier = Modifier.testTag("data-folder-path"))

    if (confirming) {
        ConfirmDialog(
            text = stringResource(Res.string.clear_image_cache_dialog),
            confirm = stringResource(Res.string.clear_image_cache),
            onConfirm = {
                scope.launch {
                    storage.clearPictures()
                    cache = storage.pictures()
                }
            },
            onDismiss = { confirming = false },
        )
    }
}

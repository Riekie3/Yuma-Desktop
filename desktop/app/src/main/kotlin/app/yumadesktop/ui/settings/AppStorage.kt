/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import app.yumadesktop.platform.Log
import coil3.ImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File

/** How full the picture cache is, and the limit it works with now. */
data class PictureCache(
    val usedBytes: Long,
    val limitBytes: Long,
)

/** What the Storage settings show and clear (task 5.12). */
class AppStorage(
    private val images: () -> ImageLoader,
    val dataFolder: File,
    private val open: (File) -> Unit = { Desktop.getDesktop().open(it) },
) {
    suspend fun pictures(): PictureCache =
        withContext(Dispatchers.IO) {
            val disk = images().diskCache
            PictureCache(disk?.size ?: 0, disk?.maxSize ?: 0)
        }

    suspend fun clearPictures() =
        withContext(Dispatchers.IO) {
            images().diskCache?.clear()
            images().memoryCache?.clear()
            Log.i("storage", "Picture cache cleared")
        }

    /** Shows the app's data folder in File Explorer. */
    suspend fun openDataFolder() =
        withContext(Dispatchers.IO) {
            runCatching { open(dataFolder) }
                .onFailure { Log.w("storage", "Could not open the data folder", it) }
            Unit
        }
}

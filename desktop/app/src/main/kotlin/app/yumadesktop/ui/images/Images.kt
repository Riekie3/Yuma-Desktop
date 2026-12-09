/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * resizeThumbnail is ported from database/src/main/kotlin/moe/rukamori/archivetune/ui/utils/YouTubeUtils.kt @ 525b6cf
 */
package app.yumadesktop.ui.images

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.disk.DiskCache
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okhttp3.Call
import okio.Path.Companion.toOkioPath
import java.io.File

/** Decoded covers kept in memory (task 1.6 limit). */
const val IMAGE_MEMORY_CACHE_BYTES = 64L * 1024 * 1024

/** Downloaded covers kept on disk, under the app's cache folder, unless set otherwise. */
const val IMAGE_DISK_CACHE_BYTES = 256L * 1024 * 1024

/** The sizes offered in Settings, in MB. */
val ImageCacheSizesMb = listOf(128, 256, 512, 1024)

/** The saved picture cache limit in bytes; a value not offered falls back to the usual size. */
fun imageCacheBytes(savedMb: Int?): Long =
    savedMb?.takeIf { it in ImageCacheSizesMb }?.let { it * 1024L * 1024 } ?: IMAGE_DISK_CACHE_BYTES

fun createImageLoader(
    cacheFolder: File,
    /** The app's network, so that pictures follow the proxy settings. */
    calls: Call.Factory? = null,
    /** Asked once, when the disk cache is first used. */
    diskBytes: () -> Long = { IMAGE_DISK_CACHE_BYTES },
    /** Runs first: hands out the saved covers of downloaded songs (task 9.7). */
    first: Interceptor? = null,
): ImageLoader =
    ImageLoader
        .Builder(PlatformContext.INSTANCE)
        .memoryCache { MemoryCache.Builder().maxSizeBytes(IMAGE_MEMORY_CACHE_BYTES).build() }
        .diskCache {
            DiskCache
                .Builder()
                .directory(File(cacheFolder, "images").toOkioPath())
                .maxSizeBytes(diskBytes())
                .build()
        }.components {
            first?.let { add(it) }
            add(if (calls == null) OkHttpNetworkFetcherFactory() else OkHttpNetworkFetcherFactory(callFactory = { calls }))
        }
        .build()

private val pathSize = Regex("w\\d+-h\\d+")
private val squareSize = Regex("=s(\\d+)")
private val brokenSizeSuffix = Regex("-s\\d+")

/**
 * Asks Google's image servers for a [size] x [size] version of a cover, so that small rows do
 * not download large pictures. Other addresses are returned unchanged.
 */
fun resizeThumbnail(
    url: String,
    size: Int,
): String {
    if (!url.contains("googleusercontent.com") && !url.contains("ggpht.com")) return url
    if (pathSize.containsMatchIn(url)) return url.replace(pathSize, "w$size-h$size")
    val match = squareSize.find(url) ?: return url
    val before = url.substring(0, match.range.first)
    val after = url.substring(match.range.last + 1)
    return "$before=s$size${after.replace(brokenSizeSuffix, "")}"
}

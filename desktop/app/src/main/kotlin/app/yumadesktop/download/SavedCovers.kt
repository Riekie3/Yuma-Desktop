/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.download

import app.yumadesktop.platform.Log
import app.yumadesktop.ui.images.resizeThumbnail
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import okio.Path.Companion.toOkioPath
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * The covers of downloaded songs (task 9.7), kept beside the downloads because the picture cache
 * may throw them away. As an image-loader [Interceptor] it hands out the saved file whenever
 * that cover is asked for, in any size, so every screen works without the internet.
 */
class SavedCovers(
    val folder: File,
    private val calls: Call.Factory,
) : Interceptor {
    /** The names of the saved files, so that asking never has to look at the disk. */
    private val names: MutableSet<String> by lazy {
        ConcurrentHashMap.newKeySet<String>().apply { folder.list()?.let(::addAll) }
    }

    /** The saved picture for [url], in any size, or null. */
    fun fileFor(url: String): File? {
        val name = nameOf(url)
        return if (name in names) File(folder, name) else null
    }

    /** Fetches and keeps the cover. True when it is (now) saved. */
    suspend fun save(url: String): Boolean =
        withContext(Dispatchers.IO) {
            if (fileFor(url)?.isFile == true) return@withContext true
            val name = nameOf(url)
            try {
                if (!folder.isDirectory && !folder.mkdirs()) throw IOException("no covers folder")
                val request = Request.Builder().url(resizeThumbnail(url, SIZE)).build()
                calls.newCall(request).execute().use { response ->
                    val body = response.body
                    if (!response.isSuccessful || body == null) return@withContext false
                    val part = File(folder, "$name.tmp")
                    part.outputStream().use { out -> body.byteStream().copyTo(out) }
                    Files.move(part.toPath(), File(folder, name).toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                names.add(name)
                true
            } catch (error: IOException) {
                Log.w(TAG, "A cover could not be saved: ${error.javaClass.simpleName}")
                false
            } catch (error: IllegalArgumentException) {
                false // not a web address
            }
        }

    /** Removes every saved cover that none of [urls] needs. */
    suspend fun keepOnly(urls: Collection<String>) =
        withContext(Dispatchers.IO) {
            val needed = urls.mapTo(HashSet(), ::nameOf)
            for (file in folder.listFiles().orEmpty()) {
                if (file.name !in needed && file.delete()) names.remove(file.name)
            }
        }

    /** Removes every saved cover, and the folder. */
    suspend fun clear() {
        keepOnly(emptyList())
        withContext(Dispatchers.IO) { folder.delete() }
    }

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = chain.request.data as? String
        val saved = url?.let(::fileFor) ?: return chain.proceed()
        val local = chain.request.newBuilder().data(saved.toOkioPath()).build()
        return chain.withRequest(local).proceed()
    }

    private fun nameOf(url: String): String =
        MessageDigest
            .getInstance("SHA-1")
            .digest(resizeThumbnail(url, SIZE).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val TAG = "download"

        /** Large enough for the album pages and the full player. */
        const val SIZE = 544
    }
}

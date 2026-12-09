/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.download

import app.yumadesktop.platform.Log
import app.yumadesktop.player.StreamSource
import app.yumadesktop.stream.ResolvedStream
import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap

/**
 * Plays a downloaded song from its file, without asking the internet anything (task 9.4), and
 * leaves every other song to [online].
 *
 * When the player could not play a file that looks sound, the next try streams the song instead.
 * The file is kept (the fault may be the sound device), and is used after all when there is no
 * way to stream.
 */
class OfflineStreamSource(
    private val downloads: DownloadStore,
    private val online: StreamSource,
) : StreamSource {
    /** Songs last given to the player as a file. */
    private val fromFile: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Songs whose file just failed: stream them next time, if possible. */
    private val doubted: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override suspend fun resolve(videoId: String): ResolvedStream {
        val copy = downloads.offlineCopy(videoId)
        val doubt = doubted.remove(videoId)
        if (copy == null) {
            fromFile.remove(videoId)
            return online.resolve(videoId)
        }
        if (doubt) {
            try {
                return online.resolve(videoId).also { fromFile.remove(videoId) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.i(TAG, "$videoId: cannot be streamed, trying the downloaded file again")
            }
        }
        fromFile.add(videoId)
        Log.i(TAG, "$videoId: playing the downloaded file")
        return copy.asStream(videoId)
    }

    override fun invalidate(videoId: String) {
        if (videoId in fromFile) doubted.add(videoId)
        online.invalidate(videoId)
    }

    private fun OfflineCopy.asStream(videoId: String) =
        ResolvedStream(
            videoId = videoId,
            url = file.absolutePath,
            headers = emptyMap(),
            itag = format?.itag ?: 0,
            mimeType = format?.mimeType.orEmpty(),
            bitrate = format?.bitrate ?: 0,
            durationMs = null,
            loudnessDb = format?.loudnessDb,
            expiresAtMs = Long.MAX_VALUE,
            client = "download",
            authFingerprint = "",
        )

    private companion object {
        const val TAG = "download"
    }
}

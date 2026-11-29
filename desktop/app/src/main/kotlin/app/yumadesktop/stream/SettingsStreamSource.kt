/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.stream

import androidx.datastore.preferences.core.Preferences
import app.yumadesktop.platform.Log
import app.yumadesktop.player.StreamSource
import app.yumadesktop.settings.LowDataModeKey
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.flow.first

/** The quality to ask for: low-data mode wins over the chosen quality. */
fun chosenQuality(preferences: Preferences): AudioQuality =
    if (preferences[LowDataModeKey] == true) {
        AudioQuality.LOW
    } else {
        AudioQuality.entries.firstOrNull { it.name == preferences[AudioQualityKey] } ?: AudioQuality.AUTO
    }

/** Streams at the quality chosen in settings. A change applies from the next song that is loaded. */
class SettingsStreamSource(
    private val resolver: StreamResolver,
    private val settings: SettingsStore,
) : StreamSource {
    override suspend fun resolve(videoId: String): ResolvedStream {
        val quality = chosenQuality(settings.data.first())
        val stream = resolver.resolve(videoId, quality)
        Log.i("stream", "$videoId: quality $quality chose itag ${stream.itag}, ${stream.bitrate / 1000} kbps")
        return stream
    }

    override fun invalidate(videoId: String) = resolver.invalidate(videoId)
}

/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/App.kt and
 * app/init/AppAsyncInitializer.kt @ 525b6cf (locale and visitor data setup).
 */
package app.yumadesktop.youtube

import app.yumadesktop.platform.Log
import app.yumadesktop.settings.ContentCountryKey
import app.yumadesktop.settings.ContentLanguageKey
import app.yumadesktop.settings.SYSTEM_DEFAULT
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.VisitorDataKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.YouTubeLocale
import java.util.Locale

/**
 * The country (`gl`) and language (`hl`) to ask YouTube Music for: the saved settings, or else
 * the Windows locale when YouTube Music supports it, or else US English.
 */
fun contentLocale(
    system: Locale,
    countrySetting: String?,
    languageSetting: String?,
): YouTubeLocale {
    val languageTag = system.toLanguageTag().replace("-Hant", "")
    val country =
        countrySetting?.takeIf { it != SYSTEM_DEFAULT }
            ?: system.country.takeIf { it in CountryCodeToName }
            ?: "US"
    val language =
        languageSetting?.takeIf { it != SYSTEM_DEFAULT }
            ?: system.language.takeIf { it in LanguageCodeToName }
            ?: languageTag.takeIf { it in LanguageCodeToName }
            ?: "en"
    return YouTubeLocale(gl = country, hl = language)
}

/**
 * Gets the shared [YouTube] client ready for use without signing in.
 * Call [prepare] before every request: it is cheap once the visitor data is known.
 */
class YouTubeSession(
    private val settings: SettingsStore,
    private val systemLocale: Locale = Locale.getDefault(),
    private val fetchVisitorData: suspend () -> Result<String> = { YouTube.visitorData() },
) {
    private val mutex = Mutex()

    suspend fun prepare() {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                YouTube.locale =
                    contentLocale(
                        systemLocale,
                        settings.get(ContentCountryKey),
                        settings.get(ContentLanguageKey),
                    )
                YouTube.visitorData = settings.get(VisitorDataKey)?.takeIf { it.isUsable() } ?: newVisitorData()
            }
        }
    }

    /**
     * The anonymous id YouTube uses for signed-out visitors. Without it requests still work,
     * so a failure (for example when offline) is only logged and retried next time.
     */
    private suspend fun newVisitorData(): String? {
        val result = fetchVisitorData()
        result.exceptionOrNull()?.let { error ->
            if (error is CancellationException) throw error
            Log.w("youtube", "Could not get visitor data", error)
        }
        return result.getOrNull()?.takeIf { it.isUsable() }?.also { settings.set(VisitorDataKey, it) }
    }

    private fun String.isUsable() = isNotBlank() && this != "null"
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.youtube

import app.yumadesktop.settings.ContentCountryKey
import app.yumadesktop.settings.ContentLanguageKey
import app.yumadesktop.settings.SYSTEM_DEFAULT
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.VisitorDataKey
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.YouTubeLocale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.Locale

class YouTubeSessionTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun localeFollowsWindowsWhenSupported() {
        assertEquals(YouTubeLocale("MY", "ms"), contentLocale(Locale.forLanguageTag("ms-MY"), null, null))
        assertEquals(YouTubeLocale("GB", "en"), contentLocale(Locale.forLanguageTag("en-GB"), SYSTEM_DEFAULT, null))
        assertEquals(YouTubeLocale("US", "en"), contentLocale(Locale.forLanguageTag("xx-ZZ"), null, null))
        // Same order as Android: the plain language wins over the full tag when both are listed.
        assertEquals(YouTubeLocale("TW", "zh"), contentLocale(Locale.forLanguageTag("zh-Hant-TW"), null, null))
    }

    @Test
    fun savedSettingsWin() {
        assertEquals(YouTubeLocale("JP", "ja"), contentLocale(Locale.US, "JP", "ja"))
    }

    @Test
    fun appliesSettingsAndFetchesVisitorDataOnce() =
        runBlocking {
            val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
            var fetches = 0
            val session = YouTubeSession(settings, Locale.US) { Result.success("visitor-${++fetches}") }

            session.prepare()
            session.prepare()

            assertEquals(1, fetches)
            assertEquals("visitor-1", YouTube.visitorData)
            assertEquals("visitor-1", settings.get(VisitorDataKey))
            assertEquals(YouTubeLocale("US", "en"), YouTube.locale)

            // A changed setting applies on the next request.
            settings.set(ContentCountryKey, "MY")
            settings.set(ContentLanguageKey, "ms")
            session.prepare()
            assertEquals(YouTubeLocale("MY", "ms"), YouTube.locale)
            settings.close()
        }

    @Test
    fun worksOfflineAndRetriesLater() =
        runBlocking {
            val settings = SettingsStore(File(temp.root, "offline.preferences_pb"))
            var online = false
            val session =
                YouTubeSession(settings, Locale.US) {
                    if (online) Result.success("visitor-late") else Result.failure(IOException("offline"))
                }

            session.prepare()
            assertNull(YouTube.visitorData)
            assertNull(settings.get(VisitorDataKey))

            online = true
            session.prepare()
            assertEquals("visitor-late", YouTube.visitorData)
            settings.close()
        }
}

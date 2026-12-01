/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.settings

import androidx.datastore.preferences.core.intPreferencesKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SettingsStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val countKey = intPreferencesKey("count")

    @Test
    fun writesReadsAndSurvivesRestart() =
        runBlocking {
            val file = File(temp.root, "settings.preferences_pb")

            val first = SettingsStore(file)
            assertNull(first.get(ContentCountryKey))
            first.set(ContentCountryKey, "MY")
            first.set(PureBlackKey, true)
            first.set(countKey, 7)
            assertEquals("MY", first.get(ContentCountryKey))
            first.close()
            assertTrue("settings file not written", file.length() > 0)

            val restarted = SettingsStore(file)
            assertEquals("MY", restarted.get(ContentCountryKey))
            assertEquals(true, restarted.get(PureBlackKey))
            assertEquals(7, restarted.get(countKey))

            restarted.set(countKey, null)
            assertNull(restarted.get(countKey))
            restarted.close()
        }

    @Test
    fun observeUsesDefaultUntilSet() =
        runBlocking {
            val store = SettingsStore(File(temp.root, "s.preferences_pb"))
            assertEquals(DarkMode.AUTO.name, store.observe(DarkModeKey, DarkMode.AUTO.name).first())
            store.set(DarkModeKey, DarkMode.ON.name)
            assertEquals(DarkMode.ON.name, store.observe(DarkModeKey, DarkMode.AUTO.name).first())
            store.close()
        }

    /** A save that has to try again must not land on top of a newer one. */
    @Test
    fun aSaveThatIsTriedAgainDoesNotUndoANewerOne() =
        runBlocking {
            assumeTrue("only Windows refuses to replace an open file", File.separatorChar == '\\')
            val file = File(temp.root, "s.preferences_pb")
            val store = SettingsStore(file)
            store.set(countKey, 0)
            // While something else has the file open, Windows will not let it be replaced.
            val reader = file.inputStream()
            val older = launch { store.edit { it[countKey] = (it[countKey] ?: 0) + 1 } }
            delay(120) // tried at once and 50 ms later, now waiting 200 ms
            reader.close()
            val newer = launch { store.edit { it[countKey] = (it[countKey] ?: 0) * 10 } }
            joinAll(older, newer)
            // Each change once, the older one first: (0 + 1) * 10.
            assertEquals(10, store.get(countKey))
            store.close()
            val restarted = SettingsStore(file)
            assertEquals(10, restarted.get(countKey))
            restarted.close()
        }

    @Test
    fun damagedFileFallsBackToDefaults() =
        runBlocking {
            val file = File(temp.root, "broken.preferences_pb").apply { writeBytes(byteArrayOf(-1, -1, -1, 0, 5)) }
            val store = SettingsStore(file)
            assertNull(store.get(ContentCountryKey))
            store.set(ContentCountryKey, "US")
            assertEquals("US", store.get(ContentCountryKey))
            store.close()
        }
}

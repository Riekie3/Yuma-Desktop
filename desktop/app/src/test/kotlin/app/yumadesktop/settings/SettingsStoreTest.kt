/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.settings

import androidx.datastore.preferences.core.intPreferencesKey
import com.sun.nio.file.ExtendedOpenOption
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.concurrent.Executors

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

    /** A thread that waits for a save must not stop the save in front of it from finishing. */
    @Test
    fun aBusyCallerDoesNotHoldUpTheLine() {
        val store = SettingsStore(File(temp.root, "s.preferences_pb"))
        val oneThread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            runBlocking(oneThread) {
                launch(start = CoroutineStart.UNDISPATCHED) { store.set(countKey, 1) }
                // The thread is taken until the second save is done.
                runBlocking { withTimeout(5_000) { store.set(countKey, 2) } }
            }
            assertEquals(2, runBlocking { store.get(countKey) })
        } finally {
            runBlocking { store.close() }
            oneThread.close()
        }
    }

    /** Windows can refuse a read for a moment too, for example while the file is being replaced. */
    @Test
    fun aReadThatIsRefusedForAMomentIsTriedAgain() =
        runBlocking {
            assumeTrue("only Windows can refuse to share a file", File.separatorChar == '\\')
            val file = File(temp.root, "s.preferences_pb")
            val first = SettingsStore(file)
            first.set(countKey, 7)
            first.close()
            val store = SettingsStore(file)
            val holder = Files.newByteChannel(file.toPath(), StandardOpenOption.READ, ExtendedOpenOption.NOSHARE_READ)
            val read = async(Dispatchers.IO) { store.get(countKey) }
            delay(120)
            holder.close()
            assertEquals(7, read.await())
            store.close()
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

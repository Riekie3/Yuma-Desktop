/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AppPathsTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun usesAppDataByDefault() {
        val paths = AppPaths.resolve(override = null, appData = "C:\\Users\\x\\AppData\\Roaming", userHome = "C:\\Users\\x")
        assertEquals(File("C:\\Users\\x\\AppData\\Roaming", "YumaDesktop"), paths.root)
        assertEquals(File(paths.root, "logs"), paths.logs)
        assertEquals(File(paths.root, "settings.preferences_pb"), paths.settingsFile)
    }

    @Test
    fun fallsBackToHomeWhenAppDataMissing() {
        val paths = AppPaths.resolve(override = null, appData = null, userHome = "C:\\Users\\x")
        assertEquals(File("C:\\Users\\x", "AppData/Roaming/YumaDesktop"), paths.root)
    }

    @Test
    fun overrideWinsAndFoldersAreCreated() {
        val dir = File(temp.root, "data")
        val paths = AppPaths.resolve(override = dir.path, appData = "ignored", userHome = "ignored")
        paths.createDirectories()
        assertEquals(dir, paths.root)
        listOf(paths.db, paths.cache, paths.logs, paths.kcef).forEach { assertTrue("$it missing", it.isDirectory) }
        assertEquals(File(dir, "kcef"), paths.kcef)
    }

    @Test
    fun aCheckRunCanUseABrowserFromElsewhere() {
        val dir = File(temp.root, "data")
        val browser = File(temp.root, "browser")
        val paths = AppPaths.resolve(override = dir.path, appData = "ignored", userHome = "ignored", browser = browser.path)
        assertEquals(browser, paths.kcef)
        assertEquals(File(dir, "kcef-profile"), paths.kcefProfile) // its own data stays in the run's folder
    }
}

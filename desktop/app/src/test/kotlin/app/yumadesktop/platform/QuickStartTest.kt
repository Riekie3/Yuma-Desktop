/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.platform

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Task 8.2: when the app builds its quick-start file, and when it leaves it alone. */
class QuickStartTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun setUp(
        sharing: Boolean = false,
        withList: Boolean = true,
        withLauncher: Boolean = true,
    ): QuickStart {
        val install = temp.newFolder("Yuma Desktop")
        val appDir = File(install, "app").apply { mkdirs() }
        val resources = File(appDir, "resources").apply { mkdirs() }
        val list = File(resources, QuickStart.CLASS_LIST).apply { if (withList) writeText("java/lang/Object\n") }
        val launcher = File(install, "Yuma Desktop.exe").apply { if (withLauncher) writeText("") }
        return QuickStart(appDir, launcher, list, "1.0.0", sharing)
    }

    @Test
    fun aNewInstallBuildsTheArchive() {
        assertNull(setUp().reasonToSkip())
    }

    @Test
    fun nothingIsDoneWhenJavaAlreadyUsesAnArchive() {
        assertEquals("in use", setUp(sharing = true).reasonToSkip())
    }

    @Test
    fun nothingIsDoneWithoutTheClassListOrLauncher() {
        assertEquals("no class list", setUp(withList = false).reasonToSkip())
        temp.delete()
        temp.create()
        assertEquals("no launcher", setUp(withLauncher = false).reasonToSkip())
    }

    @Test
    fun aFailedBuildIsNotRepeatedForTheSameVersion() =
        runBlocking {
            // The "launcher" is not a program, so the build cannot start: that counts as tried.
            val quickStart = setUp()
            quickStart.buildIfNeeded()
            assertFalse(quickStart.archive.exists())
            assertEquals("already tried for 1.0.0", quickStart.reasonToSkip())

            // A new version tries again.
            val appDir = quickStart.archive.parentFile
            val newer =
                QuickStart(
                    appDir,
                    File(appDir.parentFile, "Yuma Desktop.exe"),
                    File(appDir, "resources/${QuickStart.CLASS_LIST}"),
                    "1.0.1",
                    sharing = false,
                )
            assertNull(newer.reasonToSkip())
        }

    @Test
    fun theDumpOptionsQuoteAFolderWithSpaces() {
        val options = QuickStart.dumpOptions(File("C:/Users/A B/Yuma Desktop/app/resources/yuma-classes.lst"))
        assertTrue(options, options.startsWith("-Xshare:dump "))
        assertTrue(options, "\"-XX:SharedClassListFile=" in options && options.contains("yuma-classes.lst\""))
    }

    @Test
    fun devRunsAndTestsAreNotThePackagedApp() {
        // jpackage sets this only in the installed app.
        assertNull(System.getProperty("jpackage.app-path"))
        assertNull(QuickStart.ofThisApp("1.0.0"))
    }
}

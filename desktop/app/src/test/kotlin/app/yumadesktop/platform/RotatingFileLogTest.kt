/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.platform

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RotatingFileLogTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun appendsLines() {
        val log = RotatingFileLog(temp.root)
        log.write("first")
        log.write("second")
        log.close()
        val lines = log.file.readLines()
        assertTrue(lines == listOf("first", "second"))
    }

    @Test
    fun rotatesWhenLimitReached() {
        val log = RotatingFileLog(temp.root, maxBytes = 100)
        repeat(10) { log.write("line-$it-" + "x".repeat(20)) }
        log.close()
        val backup = File(temp.root, "yuma.log.1")
        assertTrue("backup missing", backup.isFile)
        assertTrue("current file over limit: ${log.file.length()}", log.file.length() <= 100)
        assertTrue("backup over limit: ${backup.length()}", backup.length() <= 100)
        assertTrue(log.file.readText().contains("line-9-"))
        assertFalse(File(temp.root, "yuma.log.2").exists())
    }
}

/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** standin/Pages.kt holds copies of functions of the window's page files: they must stay the same. */
class StandinPagesTest {
    private val appSources = File(System.getProperty("yuma.appSources"))

    /** The code without comments, spacing, and who may see it. */
    private fun bare(code: String) =
        code
            .replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("(?m)^\\s*//.*$"), "")
            .replace(Regex("\\b(private|internal) "), "")
            .replace(Regex("\\s+"), "")

    @Test
    fun everyCopiedDeclarationIsStillInItsFile() {
        val standin = File(appSources, "../../../brain/src/main/kotlin/standin/Pages.kt").readText().replace("\r\n", "\n")
        val parts = standin.split(Regex("(?m)^// From ")).drop(1)
        assertTrue(parts.isNotEmpty())
        for (part in parts) {
            val name = part.substringBefore('\n').trim()
            val app = bare(File(appSources, "kotlin/app/yumadesktop/$name").readText())
            val declarations =
                part
                    .substringAfter('\n')
                    .split(Regex("\n\n(?=\\S)|\n(?=(?:internal )?const )"))
                    .filter { it.isNotBlank() }
            for (declaration in declarations) {
                assertTrue("Changed in $name: copy it again\n$declaration", bare(declaration) in app)
            }
        }
    }
}

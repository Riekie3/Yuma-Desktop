package app.yumadesktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every part of `AppContent` is optional, so that a screen test can hand it only what it needs.
 * That also lets the real window forget one without any error: it happened with the downloads,
 * whose buttons and lists were then missing from the app while every screen test passed (task
 * 9.9). So this reads Main.kt and checks the window names each of them.
 */
class MainWindowWiringTest {
    private val source = File("src/main/kotlin/app/yumadesktop/Main.kt").readText().replace("\r\n", "\n")

    @Test
    fun `the real window passes every part of the app to AppContent`() {
        val parameters =
            source
                .substringAfter("\nfun AppContent(\n")
                .substringBefore("\n) {\n")
                .lines()
                .mapNotNull { Regex("""^\s{4}(\w+):""").find(it)?.groupValues?.get(1) }
        assertTrue("AppContent's parameters were not found: $parameters", parameters.size > 15)

        val window = source.substringAfter("FirstRun(settings, needsSetup").substringAfter("AppContent(\n").substringBefore("\n                )\n")
        val passed = Regex("""(?m)^\s*(\w+) = \w+,""").findAll(window).map { it.groupValues[1] }.toList()

        assertEquals("not passed by the window", emptyList<String>(), parameters - passed.toSet())
    }
}

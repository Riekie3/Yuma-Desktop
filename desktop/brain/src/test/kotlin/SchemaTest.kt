/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The brain and the app of today must build the same database, or the owner's data would be at risk. */
class SchemaTest {
    @Test
    fun databaseLayoutEqualsTheAppsOne() {
        val brain = File(System.getProperty("yuma.schemas.brain"))
        val app = File(System.getProperty("yuma.schemas.app"))
        val made = brain.walk().filter { it.isFile }.map { it.relativeTo(brain).path }.toList()
        assertTrue("The build wrote no database layout into $brain", made.isNotEmpty())
        for (name in made) {
            val original = File(app, name)
            assertTrue("$name is not in the app's schemas", original.isFile)
            assertEquals(name, Json.parseToJsonElement(original.readText()), Json.parseToJsonElement(File(brain, name).readText()))
        }
    }
}

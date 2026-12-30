/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// Step R7.5: the PC wakes from sleep while a song is on.
package app.yumadesktop.brain

import app.yumadesktop.player.Track
import app.yumadesktop.player.testTracks
import app.yumadesktop.player.waitFor
import kotlinx.serialization.builtins.ListSerializer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ResumeTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Volatile
    private var network = true
    private val brain by lazy { Harness(folder.root, connected = { network }, resumeStepMs = 100) }

    @After
    fun tearDown() = brain.close()

    @Test
    fun theSongIsAskedForAgainFromWhereItWasOnceThereIsANetwork() {
        brain.start()
        val songs = wireJson.encodeToString(ListSerializer(Track.serializer()), testTracks("ab"))
        brain.call("""{"do":"play","tracks":$songs,"index":0}""")
        waitFor("a song loaded") { brain.engines.firstOrNull()?.loads?.isNotEmpty() == true }
        val engine = brain.engines.first()
        engine.positionMs.value = 42_000
        Thread.sleep(300) // the player follows the engine

        network = false
        brain.call("""{"do":"resumed"}""")
        Thread.sleep(500)
        assertEquals("nothing is asked without a network", 1, engine.loads.size)
        network = true

        waitFor("loaded again") { engine.loads.size == 2 }
        assertEquals(engine.loads[0].id, engine.loads[1].id)
        assertEquals(42_000L, engine.loads[1].startMs)
    }
}

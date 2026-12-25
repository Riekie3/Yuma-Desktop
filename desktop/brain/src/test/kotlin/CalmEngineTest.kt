/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import app.yumadesktop.player.FakeEngine
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CalmEngineTest {
    @Test
    fun `the place is passed on calmly and its last value arrives`() {
        runBlocking {
            val engine = FakeEngine()
            val calm = CalmEngine(engine)
            val heard = mutableListOf<Long>()
            val listening = launch(start = CoroutineStart.UNDISPATCHED) { calm.positionMs.collect { heard += it } }
            for (n in 1L..50L) {
                engine.positionMs.value = n * 10
                assertEquals(n * 10, calm.positionMs.value)
                delay(5)
            }
            delay(250)
            listening.cancel()
            assertEquals(500, heard.last())
            assertTrue("heard ${heard.size} places", heard.size < 15)
        }
    }
}

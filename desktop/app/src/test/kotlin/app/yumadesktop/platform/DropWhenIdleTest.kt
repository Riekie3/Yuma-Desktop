/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.platform

import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DropWhenIdleTest {
    @Test
    fun keptWhileInUseAndDroppedAfterAWhileWithoutAsking() =
        runTest {
            var made = 0
            var dropped = 0
            val big = DropWhenIdle(5.minutes, backgroundScope, { dropped++ }) { Any().also { made++ } }
            assertFalse(big.held)

            val first = big.get()
            advanceTimeBy(4.minutes)
            // Asked for again in time: the five minutes start over.
            assertSame(first, big.get())
            advanceTimeBy(4.minutes)
            runCurrent()
            assertTrue(big.held)
            assertEquals(0, dropped)

            advanceTimeBy(2.minutes)
            runCurrent()
            assertFalse(big.held)
            assertEquals(1, dropped)

            assertNotSame(first, big.get())
            assertEquals(2, made)
        }
}

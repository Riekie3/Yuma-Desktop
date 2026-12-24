package app.yumadesktop.platform

import app.yumadesktop.ui.stats.hourName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockFormatTest {
    @Test
    fun theClockFollowsTheShortTimePattern() {
        assertTrue(uses24HourClock("HH:mm"))
        assertTrue(uses24HourClock("H:mm"))
        assertFalse(uses24HourClock("h:mm tt"))
        assertFalse(uses24HourClock(null))
    }

    @Test
    fun hoursAreWrittenEitherWay() {
        assertEquals("1 PM", hourName(13))
        assertEquals("13:00", hourName(13, clock24 = true))
        assertEquals("00:00", hourName(0, clock24 = true))
    }
}

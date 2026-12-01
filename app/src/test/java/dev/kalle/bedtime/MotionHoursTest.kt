package dev.kalle.bedtime

import org.junit.Assert.*
import org.junit.Test

class MotionHoursTest {
    @Test fun overnightWindowIncludesBothSidesOfMidnightAndExcludesEnd() {
        val hours = MotionHours()
        assertFalse(hours.contains(21 * 60 + 59))
        assertTrue(hours.contains(22 * 60))
        assertTrue(hours.contains(0))
        assertTrue(hours.contains(7 * 60 + 59))
        assertFalse(hours.contains(8 * 60))
        assertFalse(hours.contains(12 * 60))
    }
    @Test fun daytimeAndAllDayWindows() {
        assertTrue(MotionHours(8 * 60, 17 * 60).contains(12 * 60))
        assertFalse(MotionHours(8 * 60, 17 * 60).contains(23 * 60))
        for (minute in 0..1439) assertTrue(MotionHours(0, 0).contains(minute))
    }
}

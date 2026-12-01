package dev.kalle.bedtime

import org.junit.Assert.*
import org.junit.Test

class PlaybackRecoveryTest {
    private val a = JumpPosition("book", "a", 40_000)
    @Test fun onlyLargeJumpsOfferReturnAndExpireAfterSixSeconds() {
        val history = JumpReturn()
        history.record(a, a.copy(positionMs = 69_999), 100)
        assertNull(history.available("book", setOf("a"), 100))
        history.record(a, a.copy(positionMs = 70_000), 100)
        assertEquals(a, history.available("book", setOf("a"), 6_099))
        assertNull(history.available("book", setOf("a"), 6_100))
    }
    @Test fun fileJumpsOfferReturnButDeletedFileAndOtherSeriesCannotUseIt() {
        val history = JumpReturn()
        history.record(a, a.copy(uri = "b", positionMs = 0), 0)
        assertEquals(a, history.available("book", setOf("a", "b"), 1))
        assertNull(history.available("other", setOf("a", "b"), 2))
        history.record(a, a.copy(uri = "b"), 3)
        assertNull(history.available("book", setOf("b"), 4))
    }
    @Test fun returningConsumesThePointAndNewLargeJumpReplacesIt() {
        val history = JumpReturn()
        val b = a.copy(uri = "b", positionMs = 12_000)
        history.record(a, b, 0)
        history.record(b, b.copy(positionMs = 90_000), 1)
        assertEquals(b, history.available("book", setOf("a", "b"), 2))
        history.clear()
        assertNull(history.available("book", setOf("a", "b"), 2))
    }
    @Test fun identicalTimerDoesNotRestartButChangedLimitsAndInheritanceDo() {
        val timer = SleepSettings(mode = SleepMode.FIRST, minutes = 30, files = 2)
        assertFalse(shouldRestartSavedTimer(timer, timer.copy()))
        assertTrue(shouldRestartSavedTimer(timer, timer.copy(minutes = 45)))
        assertTrue(shouldRestartSavedTimer(timer, timer.copy(mode = SleepMode.LAST)))
        assertTrue(shouldRestartSavedTimer(timer, timer.copy(stopAtSectionEnd = true)))
    }
}

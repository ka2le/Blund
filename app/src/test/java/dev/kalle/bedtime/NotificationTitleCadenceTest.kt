package dev.kalle.bedtime

import org.junit.Assert.*
import org.junit.Test

class NotificationTitleCadenceTest {
    @Test fun changingLanguageAndCancellingPreviewRefreshAnUnchangedPausedTitle() {
        val cadence = NotificationTitleCadence()
        val paused = PlaybackState(showId = "a", trackUri = "1", timerSettings = SleepSettings(SleepMode.FIRST))
        val original = AppLanguage.swedish
        try {
            assertTrue(cadence.shouldUpdate(paused, 0))
            AppLanguage.previewSwedish = !original
            assertTrue(cadence.shouldUpdate(paused, 100))
            assertFalse(cadence.shouldUpdate(paused, 200))
            AppLanguage.previewSwedish = null
            assertEquals(original, AppLanguage.swedish)
            assertTrue(cadence.shouldUpdate(paused, 300))
        } finally { AppLanguage.previewSwedish = null }
    }

    @Test fun listeningTicksLeaveTheTitleAloneForTenSeconds() {
        val cadence = NotificationTitleCadence()
        val state = PlaybackState(showId = "a", trackUri = "1", playing = true, timerSettings = SleepSettings())
        assertTrue(cadence.shouldUpdate(state, 0))
        for (second in 1..9) assertFalse(cadence.shouldUpdate(state.copy(listenedMs = second * 1000L), second * 1000L))
        assertTrue(cadence.shouldUpdate(state.copy(listenedMs = 10_000), 10_000))
        assertTrue(cadence.shouldUpdate(state.copy(listenedMs = 0), 11_000))
    }

    @Test fun pauseExtensionsExpiryAndTrackChangesAreImmediate() {
        val cadence = NotificationTitleCadence()
        var state = PlaybackState(showId = "a", trackUri = "1", playing = true, timerSettings = SleepSettings())
        assertTrue(cadence.shouldUpdate(state, 0))
        state = state.copy(playing = false)
        assertTrue(cadence.shouldUpdate(state, 1000))
        state = state.copy(playing = true)
        assertTrue(cadence.shouldUpdate(state, 2000))
        state = state.copy(timeAdjustmentMs = 15_000)
        assertTrue(cadence.shouldUpdate(state, 3000))
        state = state.copy(trackUri = "2")
        assertTrue(cadence.shouldUpdate(state, 4000))
        state = state.copy(pausedForSleep = true, playing = false, listenedMs = 0)
        assertTrue(cadence.shouldUpdate(state, 5000))
    }
}

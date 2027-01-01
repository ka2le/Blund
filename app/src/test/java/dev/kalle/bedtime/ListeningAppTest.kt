package dev.kalle.bedtime

import org.junit.Assert.*
import org.junit.Test

class ListeningAppTest {
    @Test fun oneEntryPerOwnerWithNoSyntheticTracks() {
        assertEquals(2, ListeningApp.entries.map { it.id }.distinct().size)
        for (app in ListeningApp.entries) {
            assertSame(app, ListeningApp.from(app.show.id))
            assertTrue(app.show.tracks.isEmpty())
        }
        assertNull(ListeningApp.from("content://library/folder"))
    }

    @Test fun timeOnlyUsesSavedMinutesAndStepAndPreservesOff() {
        for (app in ListeningApp.entries) {
            for (mode in SleepMode.entries) {
                val preset = SleepSettings(mode, minutes = 19, minuteStep = 7)
                val result = preset.forSource(app.id)
                assertEquals(if (mode == SleepMode.OFF) mode else SleepMode.MINUTES, result.mode)
                assertEquals(19, result.minutes)
                assertEquals(7, result.minuteStep)
                assertFalse(result.stopAtSectionEnd)
                assertSame(preset, preset.forSource("content://local"))
            }
            val sectionOnly = SleepSettings(SleepMode.OFF, stopAtSectionEnd = true)
            assertEquals(SleepMode.MINUTES, sectionOnly.forSource(app.id).mode)
        }
    }

    @Test fun notificationChangesWhenTheOwnerAdvances() {
        val cadence = NotificationTitleCadence()
        val state = PlaybackState(showId = ListeningApp.BUDS.id, sourceTitle = "First")
        assertTrue(cadence.shouldUpdate(state, 10))
        assertFalse(cadence.shouldUpdate(state, 11))
        assertTrue(cadence.shouldUpdate(state.copy(sourceTitle = "Second"), 12))
    }
}

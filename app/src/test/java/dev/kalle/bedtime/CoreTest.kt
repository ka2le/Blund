package dev.kalle.bedtime

import org.junit.Assert.*
import org.junit.Test

class CoreTest {
    @Test fun onlyGuardFileBoundariesWherePlaybackMayHaveToStop() {
        val clock = SleepClock(SleepSettings(mode = SleepMode.FILES, files = 2, fadeSeconds = 0))
        assertFalse(clock.shouldPauseAtFileEnd(1000, true))
        clock.completeFile()
        assertTrue(clock.shouldPauseAtFileEnd(null, false))
        clock.addFiles(1)
        assertFalse(clock.shouldPauseAtFileEnd(1000, false))
        val section = SleepClock(SleepSettings(mode = SleepMode.OFF, stopAtSectionEnd = true))
        assertFalse(section.shouldPauseAtFileEnd(null, false))
        assertTrue(section.shouldPauseAtFileEnd(null, true))
        val first = SleepClock(SleepSettings(mode = SleepMode.FIRST, minutes = 1, files = 2))
        assertFalse(first.shouldPauseAtFileEnd(1000, true))
        assertTrue(first.shouldPauseAtFileEnd(60_000, false))
        first.completeFile()
        assertTrue(first.shouldPauseAtFileEnd(1000, false))
        val last = SleepClock(SleepSettings(mode = SleepMode.LAST, minutes = 1, files = 1))
        assertFalse(last.shouldPauseAtFileEnd(1000, false))
        last.advance(59_000)
        assertTrue(last.shouldPauseAtFileEnd(1000, false))
    }

    @Test fun pickerSetsExactRemainingTimeAndPreservesCombinedLimitsUnlessQuickTimeSelected() {
        val clock = SleepClock(SleepSettings(mode = SleepMode.LAST, minutes = 30, files = 3))
        clock.advance(4 * 60_000L + 123)
        clock.completeFile()
        clock.setTimeRemaining(10 * 60_000L + 17_000)
        assertEquals(617_000L, clock.remainingTimeMs)
        assertEquals(SleepMode.LAST, clock.settings.mode)
        assertEquals(3, clock.settings.files)
        assertEquals(1, clock.completedFiles)
        assertEquals(240_123L, clock.listenedMs)
        clock.setTimeRemaining(600_000L, timeOnly = true)
        assertEquals(SleepMode.MINUTES, clock.settings.mode)
        assertEquals(600_000L, clock.remainingTimeMs)
    }

    @Test fun oneEpisodeQuickValueCountsTheCurrentFileWithoutResettingEarlierCompletions() {
        val clock = SleepClock(SleepSettings(minutes = 30))
        repeat(4) { clock.completeFile() }
        clock.advance(1000)
        clock.setFilesRemaining(1)
        assertEquals(SleepMode.FILES, clock.settings.mode)
        assertEquals(5, clock.settings.files)
        assertEquals(4, clock.completedFiles)
        assertEquals(1000L, clock.listenedMs)
        assertFalse(clock.shouldStop())
        clock.completeFile()
        assertTrue(clock.shouldStop())
        clock.setTimeRemaining(30 * 60_000L)
        assertEquals(SleepMode.MINUTES, clock.settings.mode)
        assertFalse(clock.shouldStop())
    }

    @Test fun pickerCanStartAnOffTimerAndClampsZeroToOneSecond() {
        val clock = SleepClock(SleepSettings(mode = SleepMode.OFF))
        clock.setTimeRemaining(0)
        assertEquals(SleepMode.MINUTES, clock.settings.mode)
        assertEquals(1000L, clock.remainingTimeMs)
        assertFalse(clock.shouldStop())
    }

    @Test fun editingSecondsKeepsElapsedListeningAndExactDeadline() {
        val clock = SleepClock(SleepSettings(minutes = 30))
        clock.advance(20 * 60_000L + 30_000)
        clock.adjustTime(-5 * 60_000L + 7000)
        assertEquals(20 * 60_000L + 30_000, clock.listenedMs)
        assertEquals(4 * 60_000L + 37_000, clock.remainingMs(null, false))
        clock.advance(4 * 60_000L + 36_999)
        assertFalse(clock.shouldStop())
        clock.advance(1)
        assertTrue(clock.shouldStop())
    }

    @Test fun editingTimePreservesCombinedModeFileCountAndSavedPreset() {
        for (mode in listOf(SleepMode.FIRST, SleepMode.LAST)) {
            val preset = SleepSettings(mode = mode, minutes = 30, files = 3)
            val clock = SleepClock(preset)
            clock.completeFile()
            clock.adjustTime(-15 * 60_000L - 1000)
            assertEquals(3, clock.settings.files)
            assertEquals(1, clock.completedFiles)
            assertEquals(899_000L, clock.remainingTimeMs)
            assertEquals(mode, clock.settings.mode)
            assertEquals(30, preset.minutes)
            assertFalse(clock.shouldStop())
            assertEquals(30 * 60_000L, SleepClock(preset).remainingTimeMs)
        }
    }

    @Test fun editedTimeClampsToOneSecondAndUpperLimitAndPlusKeepsSeconds() {
        val clock = SleepClock(SleepSettings(minutes = 30))
        clock.advance(20 * 60_000L + 30_000)
        clock.adjustTime(-43_200_000L)
        assertEquals(1000L, clock.remainingTimeMs)
        assertFalse(clock.shouldStop())
        clock.addMinutes(15)
        assertEquals(901_000L, clock.remainingTimeMs)
        clock.adjustTime(43_200_000L)
        assertEquals(43_200_000L, clock.remainingTimeMs)
    }

    @Test fun timeEditingLeavesFileOnlyTimersUntouched() {
        val preset = SleepSettings(mode = SleepMode.FILES, files = 2)
        val clock = SleepClock(preset)
        clock.adjustTime(1000)
        assertEquals(preset, clock.settings)
        assertEquals(0L, clock.timeAdjustmentMs)
    }

    @Test fun addingTimeKeepsElapsedTimeAndExtendsTheDeadline() {
        val clock = SleepClock(SleepSettings(minutes = 30))
        clock.advance(20 * 60_000L)
        clock.addMinutes(15)
        assertEquals(20 * 60_000L, clock.listenedMs)
        assertEquals(25 * 60_000L, clock.remainingMs(null, false))
        clock.advance(24 * 60_000L)
        assertFalse(clock.shouldStop())
        clock.advance(60_000L)
        assertTrue(clock.shouldStop())
    }

    @Test fun addingEpisodesKeepsCompletedCountAndCurrentEpisode() {
        val clock = SleepClock(SleepSettings(mode = SleepMode.FILES, files = 3))
        clock.completeFile()
        clock.addFiles(2)
        assertEquals(1, clock.completedFiles)
        assertEquals(5, clock.settings.files)
        repeat(3) { clock.completeFile() }
        assertFalse(clock.shouldStop())
        clock.completeFile()
        assertTrue(clock.shouldStop())
    }

    @Test fun addingAnEpisodeAfterTheFileLimitExtendsWhicheverComesLast() {
        val clock = SleepClock(SleepSettings(mode = SleepMode.LAST, minutes = 30, files = 1))
        clock.advance(10 * 60_000L)
        repeat(2) { clock.completeFile() }
        clock.addFiles(1)
        assertEquals(SleepMode.LAST, clock.settings.mode)
        assertEquals(20 * 60_000L, clock.remainingTimeMs)
        clock.advance(20 * 60_000L)
        assertFalse(clock.shouldStop())
        clock.completeFile()
        assertTrue(clock.shouldStop())
    }

    @Test fun addingAtTheRemainingEpisodeLimitNeverShortensTheSession() {
        val clock = SleepClock(SleepSettings())
        clock.advance(1234)
        repeat(2) { clock.completeFile() }
        clock.setFilesRemaining(999)
        clock.addFiles(1)
        assertEquals(999, clock.settings.files - clock.completedFiles)
        assertEquals(30 * 60_000L - 1234, clock.remainingTimeMs)
        repeat(998) { clock.completeFile() }
        assertFalse(clock.shouldStop())
        clock.completeFile()
        assertTrue(clock.shouldStop())
    }

    @Test fun shortcutsKeepCombinedModesAndOtherLimits() {
        for (mode in listOf(SleepMode.FIRST, SleepMode.LAST)) {
            val clock = SleepClock(SleepSettings(mode = mode, minutes = 20, files = 2))
            clock.addMinutes(15)
            assertEquals(mode, clock.settings.mode)
            assertEquals(2, clock.settings.files)
            clock.addFiles(1)
            assertEquals(mode, clock.settings.mode)
            assertEquals(35, clock.settings.minutes)
            assertEquals(3, clock.settings.files)
        }
    }

    @Test fun episodeShortcutSwitchesTimeOnlyTimerWithoutCountingEarlierFiles() {
        val clock = SleepClock(SleepSettings(minutes = 30))
        repeat(4) { clock.completeFile() }
        clock.addFiles(1)
        assertEquals(SleepMode.FILES, clock.settings.mode)
        assertFalse(clock.shouldStop())
        clock.completeFile()
        assertTrue(clock.shouldStop())
    }

    @Test fun inactiveShortcutsStartWithOnlyTheirIncrement() {
        val time = SleepClock(SleepSettings(mode = SleepMode.OFF, minutes = 30))
        time.addMinutes(15)
        assertEquals(15 * 60_000L, time.remainingMs(null, false))
        val episodes = SleepClock(SleepSettings(mode = SleepMode.OFF, files = 9))
        episodes.addFiles(1)
        assertEquals(1, episodes.settings.files)
    }

    @Test fun extensionPreservesSectionStopAndFade() {
        val clock = SleepClock(SleepSettings(stopAtSectionEnd = true))
        clock.addMinutes(15)
        assertEquals(2000L, clock.remainingMs(2000L, true))
        assertTrue(clock.shouldStop(sectionEnded = true))
        assertEquals(15, clock.settings.fadeSeconds)
    }

    @Test fun fadeStartsEarlierForExistingAndNewTimersAndRespectsDisabledFade() {
        assertEquals(15, SleepSettings.savedFadeSeconds(8))
        assertEquals(20, SleepSettings.savedFadeSeconds(20))
        val timer = SleepClock(SleepSettings(minutes = 1))
        timer.advance(45_000)
        assertEquals(1f, timer.fadeGain(null, false), 0f)
        timer.advance(7_500)
        assertEquals(0.5f, timer.fadeGain(null, false), 0f)
        timer.advance(7_500)
        assertEquals(0f, timer.fadeGain(null, false), 0f)
        timer.addMinutes(7)
        assertEquals(1f, timer.fadeGain(null, false), 0f)
        val disabled = SleepClock(SleepSettings(mode = SleepMode.FILES, fadeSeconds = SleepSettings.savedFadeSeconds(0)))
        assertEquals(1f, disabled.fadeGain(1, true), 0f)
    }

    @Test fun numbersSortNumericallyInsideNames() {
        val names = listOf("S01E10.mp3", "S01E2.mp3", "S02E1.mp3", "S01E1.mp3")
        assertEquals(listOf("S01E1.mp3", "S01E2.mp3", "S01E10.mp3", "S02E1.mp3"), names.sortedWith(NaturalOrder))
    }

    @Test fun numberedGroupsAndDiscsSortNaturally() {
        assertEquals(listOf("1-3", "4-6", "7-9", "10-12"), listOf("10-12", "7-9", "1-3", "4-6").sortedWith(NaturalOrder))
        assertTrue(NaturalOrder.compare("CD 2", "CD 10") < 0)
    }

    @Test fun longNumbersDoNotOverflow() {
        assertTrue(NaturalOrder.compare("Episode 99999999999999999999", "Episode 100000000000000000000") < 0)
    }

    @Test fun leadingZeroNumbersRetainTheirNumericOrder() {
        assertTrue(NaturalOrder.compare("track 0002", "track 10") < 0)
    }

    @Test fun timeLimitStopsAtExactDeadline() {
        val clock = SleepClock(SleepSettings(mode = SleepMode.MINUTES, minutes = 1))
        clock.advance(59_999)
        assertFalse(clock.shouldStop())
        clock.advance(1)
        assertTrue(clock.shouldStop())
    }

    @Test fun fileTimerCountsCurrentFileAsFirstAtItsEnd() {
        val clock = SleepClock(SleepSettings(mode = SleepMode.FILES, files = 1))
        clock.advance(120_000)
        assertFalse(clock.shouldStop())
        clock.completeFile()
        assertTrue(clock.shouldStop())
    }

    @Test fun firstCanStopOnTimeOrFiles() {
        val time = SleepClock(SleepSettings(mode = SleepMode.FIRST, minutes = 1, files = 3))
        time.advance(60_000)
        assertTrue(time.shouldStop())
        val files = SleepClock(SleepSettings(mode = SleepMode.FIRST, minutes = 20, files = 1))
        files.completeFile()
        assertTrue(files.shouldStop())
    }

    @Test fun lastWaitsForTimeWhenFilesFinishFirst() {
        val clock = SleepClock(SleepSettings(mode = SleepMode.LAST, minutes = 1, files = 1))
        clock.completeFile()
        assertFalse(clock.shouldStop())
        clock.advance(60_000)
        assertTrue(clock.shouldStop())
    }

    @Test fun lastWaitsForFilesWhenTimeFinishesFirst() {
        val clock = SleepClock(SleepSettings(mode = SleepMode.LAST, minutes = 1, files = 2))
        clock.advance(60_000)
        clock.completeFile()
        assertFalse(clock.shouldStop())
        clock.completeFile()
        assertTrue(clock.shouldStop())
    }

    @Test fun sectionBoundaryOverridesLongerTimer() {
        val clock = SleepClock(SleepSettings(mode = SleepMode.LAST, minutes = 60, files = 99, stopAtSectionEnd = true))
        assertFalse(clock.shouldStop(false))
        assertTrue(clock.shouldStop(true))
    }

    @Test fun sectionCanBeOnlySleepLimit() {
        val clock = SleepClock(SleepSettings(mode = SleepMode.OFF, stopAtSectionEnd = true))
        assertTrue(clock.settings.enabled)
        assertTrue(clock.shouldStop(true))
    }

    @Test fun offDoesNotStopAtSectionBoundary() {
        val clock = SleepClock(SleepSettings(mode = SleepMode.OFF))
        clock.advance(9_000_000)
        clock.completeFile()
        assertFalse(clock.shouldStop(true))
        assertNull(clock.remainingMs(2000, true))
    }

    @Test fun fadeUsesEarlierDeadlineForFirst() {
        val clock = SleepClock(SleepSettings(mode = SleepMode.FIRST, minutes = 1, files = 1))
        clock.advance(50_000)
        assertEquals(3000L, clock.remainingMs(3000, false))
    }

    @Test fun fadeWaitsForBothDeadlinesForLast() {
        val clock = SleepClock(SleepSettings(mode = SleepMode.LAST, minutes = 1, files = 1))
        clock.advance(50_000)
        assertEquals(10_000L, clock.remainingMs(3000, false))
        clock.completeFile()
        assertEquals(10_000L, clock.remainingMs(100_000, false))
    }

    @Test fun unknownFileLengthDoesNotCausePrematureFade() {
        val clock = SleepClock(SleepSettings(mode = SleepMode.LAST, minutes = 1, files = 2))
        assertNull(clock.remainingMs(null, false))
        assertNull(clock.remainingMs(2000, false))
    }

    @Test fun sectionFadeTakesPriorityOverLastMode() {
        val clock = SleepClock(SleepSettings(mode = SleepMode.LAST, minutes = 60, files = 99, stopAtSectionEnd = true))
        assertEquals(4000L, clock.remainingMs(4000, true))
    }

    @Test fun trackKeepsFolderProvenance() {
        val track = Track("uri", "S01E03_The_Story.mp3", listOf("Season 1", "1-3"))
        assertEquals("Season 1 / 1-3", track.folderLabel)
        assertEquals("Season 1", track.section)
        assertEquals("Episode 3 · The Story", track.title)
    }

    @Test fun compactEpisodesUseFolderEvidence() {
        val track = Track("304", "how.i.met.your.mother.304.mp3", listOf("HIMYM 03 04-06"))
        assertEquals("Episode 4", track.title)
        assertEquals("Season 3", track.section)
        assertEquals(listOf("Season 3", "HIMYM 03 04-06"), track.labels)
    }

    @Test fun recognitionIsNotSpecificToAnySeries() {
        val track = Track("1205", "another.show.1205.mp3", listOf("Other Show 12 04-06"))
        assertEquals("Episode 5", track.title)
        assertEquals("Season 12", track.section)
    }

    @Test fun compactNumberWithoutEvidenceIsKeptAsWritten() {
        val track = Track("uri", "recording.304.mp3", emptyList())
        assertEquals("recording.304", track.title)
        assertNull(track.recognition.season)
    }

    @Test fun compactNumberMustMatchFolderSeasonAndRange() {
        assertEquals("recording.304", Track("a", "recording.304.mp3", listOf("Series 04 04-06")).title)
        assertEquals("recording.309", Track("b", "recording.309.mp3", listOf("Series 03 04-06")).title)
    }

    @Test fun episodeGroupsDoNotEndTheSeason() {
        val tracks = listOf(
            Track("306", "how.i.met.your.mother.306.mp3", listOf("HIMYM 03 04-06")),
            Track("307", "how.i.met.your.mother.307.mp3", listOf("HIMYM 03 07-09")),
            Track("401", "how.i.met.your.mother.401.mp3", listOf("HIMYM 04 01-03")),
        )
        assertFalse(endsSection(tracks, 0))
        assertTrue(endsSection(tracks, 1))
        assertTrue(endsSection(tracks, 2))
    }

    @Test fun chapterNamesAreRecognizedWithoutChangingTheirText() {
        assertEquals("Chapter 35 · VERITASERUM", Track("35", "CH35 VERITASERUM.mp3", emptyList()).title)
        assertEquals("Chapter 36 · THE PARTING OF THE WAYS",
            Track("36", "CH36 THE PARTING OF THE WAYS.mp3", emptyList()).title)
    }

    @Test fun numericBookFoldersRemainDistinctAndSortNaturally() {
        val tracks = listOf("10", "9", "2").map { Track(it, "Sagan om konungens återkomst.mp3", listOf(it)) }
        assertEquals(listOf("2", "9", "10"), PlaylistOrder.suggested(tracks).map { it.uri })
        assertEquals("9", tracks[1].section)
        assertEquals("Sagan om konungens återkomst", tracks[1].title)
    }

    @Test fun suggestionsSortScreenshotGroupsThenEpisodes() {
        val tracks = listOf(
            Track("306", "how.i.met.your.mother.306.mp3", listOf("HIMYM 03 04-06")),
            Track("401", "how.i.met.your.mother.401.mp3", listOf("HIMYM 04 01-03")),
            Track("304", "how.i.met.your.mother.304.mp3", listOf("HIMYM 03 04-06")),
            Track("305", "how.i.met.your.mother.305.mp3", listOf("HIMYM 03 04-06")),
        )
        assertEquals(listOf("304", "305", "306", "401"), PlaylistOrder.suggested(tracks).map { it.uri })
    }

    @Test fun suggestionsSortScreenshotChapters() {
        val tracks = listOf(35, 36, 37, 34, 31, 32, 33, 30, 29).map {
            Track("$it", "CH$it TITLE.mp3", emptyList())
        }
        assertEquals((29..37).map { "$it" }, PlaylistOrder.suggested(tracks).map { it.uri })
    }

    @Test fun manualMoveWorksBothDirectionsAndKeepsIdentity() {
        val tracks = (1..4).map { Track("$it", "$it.mp3", listOf("Group")) }
        val moved = PlaylistOrder.move(tracks, 0, 3)
        assertEquals(listOf("2", "3", "4", "1"), moved.map { it.uri })
        assertSame(tracks[0], moved[3])
        assertEquals(tracks, PlaylistOrder.move(moved, 3, 0))
        assertEquals(tracks, PlaylistOrder.move(tracks, 0, -1))
        assertEquals(tracks, PlaylistOrder.move(tracks, 3, 4))
    }

    @Test fun refreshKeepsCustomOrderDropsMissingAndAppendsNew() {
        val previous = Show("show", "Show", listOf("3", "1", "2").map {
            Track(it, "$it.mp3", listOf("Old labels"))
        }, manualOrder = true)
        val scanned = listOf("10", "2", "4", "3").map { Track(it, "$it.mp3", listOf("New labels")) }
        val result = PlaylistOrder.reconcile(previous, scanned)
        assertEquals(listOf("3", "2", "4", "10"), result.map { it.uri })
        assertTrue(result.all { it.folders == listOf("New labels") })
    }

    @Test fun automaticRefreshRebuildsSuggestedOrder() {
        val tracks = listOf("3", "1", "2").map { Track(it, "$it.mp3", emptyList()) }
        assertEquals(listOf("1", "2", "3"), PlaylistOrder.reconcile(Show("s", "Show", tracks), tracks).map { it.uri })
    }

    @Test fun suggestedResetRestoresFolderOrderWithoutMovingFiles() {
        val tracks = listOf(Track("a", "2.mp3", listOf("CD 2")), Track("b", "1.mp3", listOf("CD 1")))
        assertEquals(listOf("b", "a"), PlaylistOrder.suggested(tracks).map { it.uri })
        assertEquals(listOf("CD 2"), tracks[0].folders)
    }

    @Test fun sectionStopsFollowManuallyEditedQueue() {
        val first = Track("a", "show.301.mp3", listOf("Season 3"))
        val second = Track("b", "show.302.mp3", listOf("Season 3"))
        val nextSeason = Track("c", "show.401.mp3", listOf("Season 4"))
        assertFalse(endsSection(listOf(first, second, nextSeason), 0))
        assertTrue(endsSection(listOf(first, nextSeason, second), 0))
    }
}

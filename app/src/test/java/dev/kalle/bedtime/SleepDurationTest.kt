package dev.kalle.bedtime

import org.junit.Assert.*
import org.junit.Test

class SleepDurationTest {
    private val tracks = listOf(Track("a", "a.mp3", listOf("CD 1")),
        Track("b", "b.mp3", listOf("CD 1")), Track("c", "c.mp3", listOf("CD 2")))
    private fun remaining(settings: SleepSettings, durations: List<Long?> = listOf(600_000L, 900_000L, 300_000L),
        index: Int = 0, position: Long = 120_000L, completed: Int = 0): Long? {
        val cache = TrackDurations()
        durations.forEachIndexed { i, ms -> if (ms != null) cache.remember(tracks[i].uri, ms) }
        val clock = SleepClock(settings)
        clock.advance(60_000)
        repeat(completed) { clock.completeFile() }
        return SleepDuration.forTimer(null, tracks, index, clock, cache)?.remainingMs(clock, position)
    }

    @Test fun largeQueueTicksOnlyReadCurrentTrackAndMinutesSkipAllTrackReads() {
        val cache = TrackDurations()
        val entries = List(1_000) { Track("track$it", "item.mp3", emptyList()).also { cache.remember(it.uri, 1_000) } }
        var reads = 0
        val queue = object : AbstractList<Track>() {
            override val size = entries.size
            override fun get(index: Int): Track { reads++; return entries[index] }
        }
        val clock = SleepClock(SleepSettings(mode = SleepMode.FILES, files = 999))
        val request = SleepDuration.forTimer(null, queue, 0, clock, cache)!!
        assertEquals(999, request.upcoming.size)
        assertEquals(999_000L, request.remainingMs(clock, 0))
        reads = 0
        repeat(100) {
            cache.remember("track0", 1_000)
            assertSame(request, SleepDuration.forTimer(request, queue, 0, clock, cache))
            assertEquals(999_000L - it, request.remainingMs(clock, it.toLong()))
        }
        assertEquals(100, reads)
        clock.setTimeRemaining(75_000, timeOnly = true)
        val minutes = SleepDuration.forTimer(request, queue, 0, clock, cache)!!
        assertTrue(minutes.upcoming.isEmpty())
        reads = 0
        repeat(100) {
            assertSame(minutes, SleepDuration.forTimer(minutes, queue, 0, clock, cache))
            assertEquals(75_000L - it, minutes.remainingMs(clock, 0))
            clock.advance(1)
        }
        assertNull(SleepDuration.forTimer(minutes, queue, 0, null, cache))
        assertEquals(0, reads)
    }

    @Test fun metadataArrivalSeekRefreshAndClearKeepTheCountdownCurrent() {
        val cache = TrackDurations()
        val clock = SleepClock(SleepSettings(mode = SleepMode.OFF, stopAtSectionEnd = true))
        val request = SleepDuration.forTimer(null, tracks, 0, clock, cache)!!
        assertEquals(tracks.take(2), request.upcoming)
        cache.remember("a", 100)
        assertNull(request.remainingMs(clock, 10))
        cache.remember("b", 200)
        assertEquals(290L, request.remainingMs(clock, 10))
        cache.remember("b", 250)
        assertEquals(250L, request.remainingMs(clock, 110))
        assertEquals(350L, request.remainingMs(clock, 0))
        val seek = SleepDuration.forTimer(request, tracks, 1, clock, cache)!!
        assertEquals(230L, seek.remainingMs(clock, 20))
        val reordered = listOf(tracks[2], tracks[1], tracks[0])
        val edited = SleepDuration.forTimer(seek, reordered, 1, clock, cache)!!
        assertEquals(330L, edited.remainingMs(clock, 20))
        assertNull(SleepDuration.forTimer(edited, emptyList(), 0, clock, cache))
        assertNull(SleepDuration.forTimer(null, tracks, 3, clock, cache))
    }

    @Test fun fileTimerUsesUnplayedPartAndAllSelectedEpisodes() {
        assertEquals(480_000L, remaining(SleepSettings(mode = SleepMode.FILES)))
        assertEquals(1_380_000L, remaining(SleepSettings(mode = SleepMode.FILES, files = 2)))
        assertEquals(780_000L, remaining(SleepSettings(mode = SleepMode.FILES, files = 2), index = 1, completed = 1))
        assertEquals(0L, remaining(SleepSettings(mode = SleepMode.FILES), completed = 1))
    }

    @Test fun unknownFutureDurationNeverBecomesAMisleadingPartialTotal() {
        assertNull(remaining(SleepSettings(mode = SleepMode.FILES, files = 2), listOf(600_000L, null, 300_000L)))
        assertEquals(480_000L, remaining(SleepSettings(mode = SleepMode.FILES), listOf(600_000L, null, null)))
    }

    @Test fun bookLimitTracksTheLiveRequestWithoutChangingItsCountOrEstimate() {
        val cache = TrackDurations()
        tracks.forEach { cache.remember(it.uri, 1_000) }
        val clock = SleepClock(SleepSettings(mode = SleepMode.FILES))
        var previous: SleepDuration? = null
        fun checkAt(index: Int, expectedMs: Long, expectedLimit: Int?): SleepDuration {
            val request = SleepDuration.forTimer(previous, tracks, index, clock, cache)!!
            previous = request
            val ms = request.remainingMs(clock, 100)
            assertEquals(expectedMs, ms)
            assertEquals(expectedLimit, request.bookLimit(clock, ms, tracks[index].uri))
            return request
        }
        checkAt(1, 900L, null)
        clock.addFiles(1)
        val two = checkAt(1, 1_900L, null)
        clock.addFiles(1)
        assertSame(two, checkAt(1, 1_900L, 2))
        checkAt(2, 900L, 1)
        checkAt(0, 2_900L, null)
        assertEquals(3, clock.settings.files)
        clock.completeFile()
        checkAt(1, 1_900L, null)
        clock.addFiles(1)
        checkAt(1, 1_900L, 2)
        clock.setFilesRemaining(2)
        checkAt(1, 1_900L, null)
    }

    @Test fun bookLimitRequiresAKnownPlayableEstimateAndTheBookToBeTheConstraint() {
        val cache = TrackDurations()
        cache.remember("b", 1_000)
        fun limit(mode: SleepMode = SleepMode.FILES, section: Boolean = false, index: Int = 1,
            position: Long = 0, uri: String? = tracks[index].uri): Int? {
            val clock = SleepClock(SleepSettings(mode = mode, files = 4, stopAtSectionEnd = section))
            val request = SleepDuration.forTimer(null, tracks, index, clock, cache)!!
            return request.bookLimit(clock, request.remainingMs(clock, position), uri)
        }
        assertNull(limit())
        cache.remember("c", 1_000)
        assertEquals(2, limit())
        assertNull(limit(uri = "c"))
        assertNull(limit(uri = null))
        assertNull(limit(index = 2, position = 1_000))
        assertNull(limit(section = true))
        assertEquals(1, limit(section = true, index = 2))
        for (mode in listOf(SleepMode.OFF, SleepMode.MINUTES, SleepMode.FIRST, SleepMode.LAST))
            assertNull(limit(mode))
    }

    @Test fun firstLastSectionAndQueueEndUseTheActualBoundaries() {
        assertEquals(240_000L, remaining(SleepSettings(mode = SleepMode.FIRST, minutes = 5, files = 2)))
        assertEquals(1_380_000L, remaining(SleepSettings(mode = SleepMode.LAST, minutes = 5, files = 2)))
        assertEquals(1_380_000L, remaining(SleepSettings(mode = SleepMode.OFF, stopAtSectionEnd = true)))
        assertEquals(1_380_000L, remaining(SleepSettings(mode = SleepMode.FILES, files = 3, stopAtSectionEnd = true)))
        assertEquals(1_680_000L, remaining(SleepSettings(mode = SleepMode.FILES, files = 99)))
    }
}

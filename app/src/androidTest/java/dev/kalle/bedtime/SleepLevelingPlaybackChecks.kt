package dev.kalle.bedtime

import android.app.Instrumentation
import android.content.Context
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Real renderer and natural-end callbacks, isolated from the user's library and preferences. */
@UnstableApi
internal fun runSleepAndLevelingChecks(instrumentation: Instrumentation, context: Context,
    source: File, results: MutableList<String>) {
    var engine: PlaybackEngine? = null
    var session: MediaSession? = null
    var controller: MediaController? = null
    val offset = AtomicLong(0)
    fun main(action: () -> Unit) {
        var failure: Throwable? = null
        instrumentation.runOnMainSync { try { action() } catch (error: Throwable) { failure = error } }
        failure?.let { throw it }
    }
    fun await(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 8000
        while (SystemClock.elapsedRealtime() < deadline) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            SystemClock.sleep(20)
        }
        error("Timed out: $label; state=${engine?.state?.value}")
    }
    fun passed(label: String) { results += label }
    val library = Library(context)
    val show = Show("behavior-test", "Behavior test", listOf(
        Track(source.toURI().toString(), "first.wav", listOf("CD 1")),
        Track(source.toURI().toString() + "#second", "second.wav", listOf("CD 2")),
    ))
    fun start(settings: SleepSettings, playlist: Show = show) {
        main {
            engine?.release()
            library.saveSleep(playlist.id, settings)
            engine = PlaybackEngine(context, library) { SystemClock.elapsedRealtime() + offset.get() }
                .also { it.playShow(playlist, startOver = true) }
        }
        await("playing") { engine!!.player.isPlaying }
    }
    fun playThroughFirstFile() {
        val transitions = mutableListOf<Int>()
        var paused = false
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) paused = true
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                transitions += reason
            }
        }
        main {
            engine!!.player.addListener(listener)
            engine!!.seek(59_500)
        }
        await("automatic advance to the second file") {
            engine!!.player.currentMediaItemIndex == 1 && engine!!.player.isPlaying
        }
        main {
            engine!!.player.removeListener(listener)
            check(!paused && transitions == listOf(Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)) {
                "Expected one uninterrupted transition, paused=$paused, reasons=$transitions"
            }
            check(engine!!.player.volume == 1f)
            check(library.progress(show.id).uri == engine!!.player.getMediaItemAt(1).mediaId)
        }
    }
    fun assertReset(settings: SleepSettings, index: Int? = null, queueSize: Int = show.tracks.size) {
        await("sleep pause") { engine!!.state.value.pausedForSleep }
        offset.addAndGet(5_100)
        await("timer completion") { !engine!!.player.playWhenReady &&
            engine!!.state.value.timerSettings == settings.takeIf { it.enabled } &&
            engine!!.state.value.listenedMs == 0L && engine!!.state.value.completedFiles == 0 }
        main {
            val state = engine!!.state.value
            check(state.message == null) { "Timer reset should be silent: $state" }
            check(state.timerSettings == settings.takeIf { it.enabled }) { "Wrong reset preset: $state" }
            check(state.listenedMs == 0L && state.completedFiles == 0) { "Counters were not reset: $state" }
            if (index != null) {
                check(engine!!.player.currentMediaItemIndex == index)
                check(engine!!.player.currentPosition < 100) { "Next file was not prepared at zero" }
            }
            check(engine!!.player.mediaItemCount == queueSize) { "Queue was cleared" }
            check(engine!!.player.volume == 1f) { "Sleep fade was not restored" }
            check(!engine!!.player.isPlaying)
            check(state.pausedForSleep && engine!!.motionEligible) { "Timer expiry must retain shake-to-play eligibility" }
        }
    }
    try {
        start(SleepSettings(mode = SleepMode.FILES, files = 2))
        main {
            engine!!.player.pause()
            engine!!.seek(5000)
            check(engine!!.state.value.previousRestarts) { "First episode must offer restart" }
            engine!!.previous()
            check(engine!!.player.currentMediaItemIndex == 0 && engine!!.player.currentPosition == 0L)
            engine!!.next()
            engine!!.seek(10_000)
            check(!engine!!.state.value.previousRestarts) { "Previous should remain available at ten seconds" }
            engine!!.previous()
            check(engine!!.player.currentMediaItemIndex == 0 && engine!!.player.currentPosition == 0L)
        }
        passed("Back restarts the first episode and skips to the previous at ten seconds while paused")
        main {
            engine!!.next()
            engine!!.seek(10_001)
            check(engine!!.state.value.previousRestarts) { "After ten seconds Back must offer restart" }
            engine!!.previous()
            check(engine!!.player.currentMediaItemIndex == 1 && engine!!.player.currentPosition == 0L)
            check(!engine!!.state.value.previousRestarts) { "Restart must immediately offer previous" }
            engine!!.player.play()
        }
        await("playing after restart") { engine!!.player.isPlaying }
        await("five seconds after restart") { engine!!.player.currentPosition >= 5000 }
        main {
            check(!engine!!.state.value.previousRestarts)
            engine!!.previous()
            check(engine!!.player.currentMediaItemIndex == 0 && engine!!.player.currentPosition < 200)
            check(engine!!.state.value.previousRestarts)
            check(engine!!.state.value.completedFiles == 0) { "Back must not consume the file timer" }
            check(library.progress(show.id).uri == show.tracks[0].uri)
        }
        passed("Back changes action after restart and still skips previous after five seconds of playback")
        main { engine!!.next(); engine!!.seek(9000) }
        await("previous action before threshold") { !engine!!.state.value.previousRestarts }
        await("restart action after threshold") {
            engine!!.player.currentPosition > 10_000 && engine!!.state.value.previousRestarts
        }
        passed("Back icon state changes automatically as playback passes ten seconds")

        val editPreset = SleepSettings(minutes = 30, fadeSeconds = 0)
        start(editPreset)
        main {
            engine!!.player.pause()
            val before = engine!!.state.value
            engine!!.adjustTimerTime(-61_000L)
            val after = engine!!.state.value
            check(after.timerRevision != before.timerRevision)
            check(after.listenedMs == before.listenedMs && after.completedFiles == before.completedFiles)
            check(after.timerSettings!!.minutes * 60_000L + after.timeAdjustmentMs == 30 * 60_000L - 61_000L)
            check(library.sleep(show.id) == editPreset)
            check(!engine!!.player.playWhenReady && after.message == null)
            engine!!.extendTimer(minutes = true)
            check(engine!!.state.value.timerRevision != after.timerRevision)
            check(engine!!.state.value.timeAdjustmentMs == after.timeAdjustmentMs)
            engine!!.adjustTimerTime(-43_200_000L)
            val short = engine!!.state.value
            check(short.timerSettings!!.minutes * 60_000L + short.timeAdjustmentMs - short.listenedMs == 1000L)
            engine!!.player.play()
        }
        await("edited timer playing") { engine!!.player.isPlaying }
        val shortRevision = engine!!.state.value.timerRevision
        offset.addAndGet(2000)
        assertReset(editPreset)
        check(engine!!.state.value.timerRevision != shortRevision)
        main { check(engine!!.state.value.timeAdjustmentMs == 0L) }
        passed("Second-precision timer editing preserves elapsed time, pause and presets; plus retains seconds; expiry resets the preset and clears edits")

        main {
            check(!engine!!.player.playWhenReady)
            val pickerRevision = engine!!.state.value.timerRevision
            engine!!.setTimerTime(617_000L, timeOnly = true)
            var edited = engine!!.state.value
            check(edited.timerSettings!!.minutes * 60_000L + edited.timeAdjustmentMs - edited.listenedMs == 617_000L)
            engine!!.setTimerFiles(1)
            edited = engine!!.state.value
            check(edited.timerSettings!!.mode == SleepMode.FILES && edited.timerSettings.files - edited.completedFiles == 1)
            engine!!.setTimerTime(1_800_000L, timeOnly = true)
            check(engine!!.state.value.timerRevision == pickerRevision)
            check(engine!!.state.value.timerSettings!!.mode == SleepMode.MINUTES)
            engine!!.restoreTimerPreset()
            check(engine!!.state.value.timerRevision != pickerRevision)
            check(engine!!.state.value.timerSettings == editPreset && engine!!.state.value.timeAdjustmentMs == 0L)
            check(!engine!!.player.playWhenReady && library.sleep(show.id) == editPreset)
            check(engine!!.extendOrPlay()) // Picker edits and Saved preserve eligibility after timer expiry.
            check(engine!!.player.playWhenReady && engine!!.state.value.timerSettings == editPreset)
        }
        passed("Timer picker quick durations, current-episode limit and Saved preserve pause/presets and allow ordinary shake-to-play after expiry")

        val preset = SleepSettings(minutes = 1)
        start(preset)
        main {
            check(!engine!!.extendFromVolumeKey())
            engine!!.seek(20_000)
            engine!!.setTimerTime(7_500)
        }
        await("fade") { engine!!.player.isPlaying && engine!!.player.volume in 0.2f..0.51f }
        main {
            check(engine!!.extendFromVolumeKey())
            check(!engine!!.extendFromVolumeKey() && engine!!.player.volume == 1f)
            engine!!.setTimerTime(1_000)
        }
        offset.addAndGet(1_100)
        await("grace") { engine!!.state.value.sleepGrace }
        main {
            offset.addAndGet(4_000)
            check(engine!!.player.volume == 0f && engine!!.player.currentPosition >= 20_000)
            check(engine!!.extendFromVolumeKey())
            check(!engine!!.state.value.sleepGrace && engine!!.player.volume == 1f)
            offset.addAndGet(2_000)
        }
        await("continued after stale deadline") { engine!!.player.isPlaying && engine!!.state.value.listenedMs > 3000 }
        main {
            check(engine!!.player.currentPosition >= 20_000 && !engine!!.state.value.pausedForSleep)
            check(library.sleep(show.id) == preset)
            engine!!.setTimerTime(1_000)
        }
        offset.addAndGet(1_100)
        await("second hold") { engine!!.state.value.sleepGrace }
        main {
            engine!!.extendTimer(minutes = true)
            check(engine!!.player.playWhenReady && engine!!.player.volume == 1f)
            engine!!.setTimerTime(1_000)
        }
        offset.addAndGet(1_100)
        await("third hold") { engine!!.state.value.sleepGrace }
        main {
            check(engine!!.extendOrPlay() && engine!!.player.playWhenReady)
            engine!!.setTimerTime(1_000)
        }
        offset.addAndGet(1_100)
        await("manual pause during hold") { engine!!.state.value.sleepGrace }
        main {
            engine!!.player.pause()
            check(!engine!!.extendFromVolumeKey() && !engine!!.extendOrPlay())
            offset.addAndGet(6_000)
        }
        SystemClock.sleep(200)
        main { check(!engine!!.player.playWhenReady && engine!!.player.currentPosition >= 20_000) }
        passed("Fade and silent hold support volume, +minutes and motion extension; manual Pause revokes rescue and rewind")
        main {
            engine!!.player.play()
            engine!!.setTimerTime(1_000)
        }
        await("playing before seek check") { engine!!.player.isPlaying }
        offset.addAndGet(1_100)
        await("hold before seek") { engine!!.state.value.sleepGrace }
        main {
            engine!!.seek(12_000)
            check(!engine!!.state.value.sleepGrace && !engine!!.extendFromVolumeKey())
            offset.addAndGet(6_000)
        }
        SystemClock.sleep(200)
        main { check(!engine!!.player.playWhenReady && engine!!.player.currentPosition == 12_000L) }
        passed("Seeking during the silent hold cancels the pending rewind without starting playback")
        start(preset)
        offset.addAndGet(10_000)
        await("elapsed listening") { engine!!.state.value.listenedMs >= 10_000 }
        main { engine!!.togglePlay() }
        var pausedElapsed = 0L
        main { pausedElapsed = engine!!.state.value.listenedMs }
        offset.addAndGet(120_000)
        SystemClock.sleep(200)
        main { check(engine!!.state.value.listenedMs == pausedElapsed) }
        passed("Ordinary pause freezes elapsed listening time")

        main { engine!!.player.play() } // The same underlying Play path as MediaSession controllers.
        await("controller Play resumes") { engine!!.player.isPlaying }
        main { check(engine!!.state.value.listenedMs >= pausedElapsed) }
        offset.addAndGet(60_000)
        assertReset(preset)
        var stoppedPosition = 0L
        main {
            stoppedPosition = engine!!.player.currentPosition
            check(stoppedPosition == 0L) { "Timed expiry within two minutes must rewind to the file start" }
            val saved = library.progress(show.id)
            // Pause is asynchronous at the renderer; the reported position can settle a few ms
            // beyond the main-thread pause/save call.
            check(abs(saved.positionMs - stoppedPosition) < 200) { "Saved $saved; paused at $stoppedPosition" }
            check(saved.uri == engine!!.player.currentMediaItem!!.mediaId)
        }
        passed("Minute expiry pauses, rewinds to the file start within two minutes, saves position, resets preset/counters and restores fade")
        offset.addAndGet(120_000)
        SystemClock.sleep(200)
        val controllerFuture = AtomicReference<ListenableFuture<MediaController>>()
        main {
            check(engine!!.state.value.listenedMs == 0L)
            session = MediaSession.Builder(context, engine!!.player).setId("sleep-reset-test").build()
            controllerFuture.set(MediaController.Builder(context, session!!.token).buildAsync())
        }
        controller = controllerFuture.get().get(5, TimeUnit.SECONDS)
        main { controller!!.pause() }
        await("explicit controller Pause disarms an already timer-paused session") {
            !engine!!.state.value.pausedForSleep && !engine!!.motionEligible
        }
        main {
            check(engine!!.state.value.timerSettings == preset && engine!!.state.value.listenedMs == 0L)
            check(!engine!!.extendOrPlay())
            engine!!.player.playWhenReady = true
        }
        await("explicit Play after disarming") { engine!!.player.isPlaying }
        main { engine!!.setTimerTime(1000L) }
        offset.addAndGet(2000)
        assertReset(preset)
        passed("A real MediaController Pause disarms shake-to-play even when already paused by timer expiry; a later genuine timer expiry arms it again")
        main { controller!!.play() }
        await("restart from media Play") { engine!!.player.isPlaying }
        main {
            check(engine!!.player.currentPosition >= stoppedPosition)
            check(engine!!.state.value.listenedMs < 10_000)
            check(engine!!.state.value.message == null)
            controller!!.release(); controller = null
            session!!.release(); session = null
        }
        passed("Media Play resumes the stopped position with a fresh timer")
        main {
            engine!!.player.stop()
            check(engine!!.player.playbackState == Player.STATE_IDLE && !engine!!.motionEligible)
            check(!engine!!.extendOrPlay())
            engine!!.togglePlay()
        }
        await("explicit Play prepares an idle queue") { engine!!.player.isPlaying }
        passed("Manual Stop disarms motion; explicit Play prepares the retained idle queue before resuming")

        start(preset)
        main { engine!!.extendTimer(minutes = true) }
        offset.addAndGet(46 * 60_000L)
        assertReset(preset)
        passed("Expiry discards temporary extensions and restores the saved per-show preset")

        val inherited = SleepSettings(minutes = 2)
        start(preset)
        main { library.saveDefaults(inherited); library.restoreSleep(show.id) }
        offset.addAndGet(60_000)
        assertReset(inherited)
        passed("An inherited global default is used for the reset")

        val off = SleepSettings(mode = SleepMode.OFF)
        start(off)
        main { engine!!.extendTimer(minutes = true) }
        offset.addAndGet(16 * 60_000L)
        assertReset(off)
        passed("A temporary timer resets to Off when the saved preset is Off")

        // A third file distinguishes a timer stop at the second boundary from the queue ending.
        val threeFiles = show.copy(tracks = show.tracks + Track(source.toURI().toString() + "#third",
            "third.wav", listOf("CD 2")))
        val twoFileTimer = SleepSettings(mode = SleepMode.FILES, files = 2)
        start(twoFileTimer, threeFiles)
        playThroughFirstFile()
        main {
            check(engine!!.state.value.completedFiles == 1)
            engine!!.seek(59_500)
        }
        assertReset(twoFileTimer, index = 2, queueSize = threeFiles.tracks.size)
        passed("Two-file timer advances uninterrupted, counts once and stops before the third file")

        for (settings in listOf(
            SleepSettings(mode = SleepMode.FILES, files = 1),
            SleepSettings(mode = SleepMode.FIRST, minutes = 30, files = 1),
            SleepSettings(mode = SleepMode.LAST, minutes = 1, files = 1),
            SleepSettings(mode = SleepMode.OFF, stopAtSectionEnd = true),
        )) {
            start(settings)
            // LAST must reach its time condition first, without stopping until the file ends.
            if (settings.mode == SleepMode.LAST) offset.addAndGet(60_000)
            main { engine!!.seek(59_500) }
            assertReset(settings, index = 1)
            passed("${settings.mode} natural boundary pauses before next file and resets counters")
        }

        start(SleepSettings(mode = SleepMode.FILES, files = 1))
        main { engine!!.next() }
        await("manual skip") { engine!!.player.currentMediaItemIndex == 1 && engine!!.player.isPlaying }
        main { check(engine!!.state.value.completedFiles == 0) }
        passed("Manual skip does not consume a file timer")

        val filePreset = SleepSettings(mode = SleepMode.FILES, files = 1)
        start(filePreset)
        main { engine!!.next(); engine!!.seek(59_500) }
        assertReset(filePreset)
        main { check(engine!!.player.currentPosition >= 59_500L) { "Final-file expiry must not rewind" } }
        passed("Timer expiry at the last file still resets the saved preset")
        main { engine!!.togglePlay() }
        await("restart after final-file expiry") { engine!!.player.isPlaying && engine!!.player.currentMediaItemIndex == 0 }
        main {
            check(engine!!.state.value.timerSettings == filePreset)
            check(engine!!.state.value.completedFiles == 0)
        }
        passed("Play after final-file expiry retains the app's restart-from-first-file behavior")

        start(off)
        playThroughFirstFile()
        passed("Timer off advances without pausing or seeking and saves the next file")
        main { engine!!.seek(59_500) }
        await("whole show end") {
            !engine!!.player.playWhenReady && engine!!.state.value.notice == PlaybackNotice.END_OF_BOOK
        }
        main {
            check(engine!!.state.value.message == uiText("End of book/show", "Slut på boken eller serien"))
        }
        passed("Whole-show end still stops playback with timer off")

        main {
            val playback = engine!!
            playback.seek(playback.state.value.durationMs)
            val endpoint = playback.state.value
            check(endpoint.notice == PlaybackNotice.END_OF_BOOK) { "End notice lost at endpoint: $endpoint" }
            passed("Endpoint seek retained the end notice at ${endpoint.positionMs} of ${endpoint.durationMs} ms")
            playback.previous()
            val restarted = playback.state.value
            check(restarted.index == 1 && restarted.positionMs == 0L && restarted.canReturnToJump)
            check(restarted.message == null && !restarted.timerActive && !restarted.playRequested)
            playback.cancelTimer()
            playback.seek(5_000)
            check(playback.state.value.notice == PlaybackNotice.TIMER_OFF)
        }
        passed("Restart clears only the end notice, preserving Undo, pause and separate timer-off feedback")

        start(editPreset)
        main { engine!!.next(); engine!!.seek(59_500) }
        await("whole show end before timer expiry") { engine!!.state.value.notice == PlaybackNotice.END_OF_BOOK }
        main { engine!!.seek(30_000) }
        await("paused after seeking back") { engine!!.player.playbackState == Player.STATE_READY }
        main {
            val paused = engine!!.state.value
            check(paused.index == 1 && paused.positionMs == 30_000L)
            check(paused.message == null && !paused.timerActive && !paused.playRequested)
            engine!!.togglePlay()
        }
        await("resume after seeking back") { engine!!.player.isPlaying }
        main {
            val resumed = engine!!.state.value
            check(resumed.index == 1 && resumed.positionMs in 30_000L..32_000L)
            check(resumed.timerSettings == editPreset && resumed.message == null)
        }
        passed("Seeking back after completion clears the notice and leaves the saved timer stopped until Play")

        library.levelingStrength = 100
        library.quietEnabled = true
        library.quietOutputPercent = 5
        val soft = File(context.filesDir, "soft.wav")
        writeTestWave(soft, peak = 1000, seconds = 4)
        val mixed = show.copy(tracks = listOf(show.tracks.first(), Track(soft.toURI().toString(), soft.name, emptyList())))
        start(off, mixed)
        // Observe decoded samples across the boundary, including those buffered ahead
        // of the player callback. At 5% Quiet, the two settled amplitudes are 210 and 200.
        val smallest = AtomicInteger(Int.MAX_VALUE)
        val largest = AtomicInteger(0)
        main {
            engine!!.quietAudio.outputObserver = { buffer ->
                var low = smallest.get()
                var high = largest.get()
                while (buffer.hasRemaining()) {
                    val amplitude = abs(buffer.short.toInt())
                    low = minOf(low, amplitude)
                    high = maxOf(high, amplitude)
                }
                smallest.set(low)
                largest.set(high)
            }
        }
        playThroughFirstFile()
        await("first 500 ms of quiet file") { engine!!.player.currentPosition >= 500 }
        check(smallest.get() in 198..202 && largest.get() in 208..212) {
            "Leveling across a 12x drop in amplitude produced PCM ${smallest.get()}..${largest.get()}"
        }
        passed("Loud to quiet automatic transition stays level from the first sample (PCM ${smallest.get()}..${largest.get()})")

        start(SleepSettings(mode = SleepMode.OFF))
        val peak = AtomicInteger(0)
        val minimum = AtomicInteger(0)
        main {
            engine!!.quietAudio.outputObserver = { buffer ->
                var maximumValue = 0
                var minimumValue = Int.MAX_VALUE
                while (buffer.hasRemaining()) {
                    val value = abs(buffer.short.toInt())
                    maximumValue = maxOf(maximumValue, value)
                    minimumValue = minOf(minimumValue, value)
                }
                peak.set(maximumValue); minimum.set(minimumValue)
            }
        }
        await("strong leveling before Quiet") { peak.get() in 180..260 && minimum.get() in 180..260 }
        passed("Saved Strong leveling reaches real renderer before 5% Quiet attenuation (PCM ${peak.get()})")
        main { engine!!.setLevelingStrength(0) }
        await("disable leveling live") { peak.get() == 600 && minimum.get() == 600 }
        passed("Live leveling off restores exact 5% Quiet output (PCM 600)")
        main { engine!!.setLevelingStrength(100) }
        await("enable leveling live") { peak.get() in 180..260 && minimum.get() in 180..260 }
        main { check(Library(context).audio(show.id).levelingStrength == 100) }
        passed("Live Strong change works and persists across Library reload")
        main { engine!!.seek(5000) }
        await("seek preserves leveling") { engine!!.player.playbackState == Player.STATE_READY && peak.get() in 180..260 }
        passed("Seeking retains leveling and Quiet")

        val other = show.copy(id = "other-series", name = "Other series")
        main {
            library.saveSleep(other.id, SleepSettings(mode = SleepMode.FILES, files = 2))
            library.saveAudio(other.id, AudioSettings(true, 20, 0))
            engine!!.playShow(other, startOver = true)
        }
        await("other series applies its own output and leveling") { peak.get() == 2400 && minimum.get() == 2400 }
        await("two-file duration metadata loaded") { engine!!.state.value.sleepRemainingMs?.let { it in 110_000..120_000 } == true }
        main {
            val playback = engine!!
            check(playback.state.value.bookLimit == null)
            playback.extendTimer(minutes = false)
            val extended = playback.state.value
            check(extended.bookLimit == 2 && extended.timerSettings?.files == 3)
            check(extended.playRequested && library.sleep(other.id).files == 2)
        }
        passed("Extending beyond the book exposes two playable episodes and retains the three-episode request")
        main {
            check(engine!!.state.value.levelingStrength == 0)
            check(Library(context).audio(show.id) == AudioSettings(true, 5, 100))
            check(Library(context).audio(other.id) == AudioSettings(true, 20, 0))
            engine!!.playShow(show, startOver = true)
        }
        await("return to original series restores its sound") { peak.get() in 180..260 && minimum.get() in 180..260 }
        passed("Series switches restore independent persisted Quiet output and leveling through the real PCM renderer")
        passed("Episode-only timer resolves the real duration of both upcoming audio files")
    } finally {
        main { controller?.release(); session?.release(); engine?.release() }
    }
}

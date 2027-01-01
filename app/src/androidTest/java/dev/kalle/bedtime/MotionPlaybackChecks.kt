package dev.kalle.bedtime

import android.app.Instrumentation
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.sin

/** Repeatable sensor traces through the actual lab, wake lock, playback engine and sleep timer. */
@UnstableApi
internal fun runMotionPlaybackChecks(instrumentation: Instrumentation, context: Context,
    source: File, results: MutableList<String>) {
    fun main(action: () -> Unit) {
        var failure: Throwable? = null
        instrumentation.runOnMainSync { try { action() } catch (error: Throwable) { failure = error } }
        failure?.let { throw it }
    }
    val input = TraceMotionInput(context)
    var foreground = true
    var visible = false
    var engine: PlaybackEngine? = null
    var lab: MotionLab? = null
    val offset = AtomicLong(0)
    val library = Library(context)
    val preset = SleepSettings(minutes = 3)
    val show = Show("motion-test", "Motion test", listOf(Track(source.toURI().toString(), "motion.wav", emptyList())))
    fun await(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 5000
        while (SystemClock.elapsedRealtime() < deadline) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            SystemClock.sleep(20)
        }
        error("Timed out: $label; lab=${lab?.state?.value}; playback=${engine?.state?.value}")
    }
    fun trace(durationMs: Long, moving: Boolean = false, overlap: Boolean = false, rock: Boolean = false) {
        val start = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - start < durationMs) {
            main {
                val now = SystemClock.elapsedRealtime()
                val wave = if (moving) sin((now - start) / 1000.0 * 2 * PI * 2).toFloat() else 0f
                input.send(Sensor.TYPE_ACCELEROMETER, now, MotionVector(if (overlap) wave * 20 else 0f, 0f, 9.81f))
                input.send(Sensor.TYPE_LINEAR_ACCELERATION, now, MotionVector(if (overlap) wave * 8 else 0f, 0f, 0f))
                input.send(Sensor.TYPE_GYROSCOPE, now, MotionVector(if (rock) wave * 3 else 0f, 0f, if (rock) 0f else wave * 3))
            }
            SystemClock.sleep(20)
        }
    }
    try {
        main {
            library.saveSleep(show.id, preset)
            engine = PlaybackEngine(context, library) { SystemClock.elapsedRealtime() + offset.get() }
            engine!!.playShow(show, startOver = true, autoPlay = false)
            lab = MotionLab(context, engine!!, { foreground }, { visible }, input)
            lab!!.setTesting(true)
            check(lab!!.holdingWakeLock && input.started)
        }
        trace(1600)
        main { check(lab!!.state.value.ready) }
        trace(1600, moving = true)
        await("shake resumes a paused player") { engine!!.player.isPlaying && lab!!.state.value.triggers == 1 }
        trace(200, moving = true)
        main { check(lab!!.state.value.triggers == 1) { "Motion retriggered before cooldown" } }
        results += "Motion lab: selected swing resumes paused media and respects the cooldown"

        offset.addAndGet(3 * 60_000L)
        await("silent hold") { engine!!.state.value.sleepGrace }
        offset.addAndGet(5_100)
        await("sleep expiry") { !engine!!.player.playWhenReady && engine!!.state.value.listenedMs == 0L }
        main { check(engine!!.state.value.timerSettings == preset) }
        trace(3000)
        trace(1600, moving = true)
        await("shake after sleep expiry") { engine!!.player.isPlaying && lab!!.state.value.triggers == 2 }
        main {
            check(engine!!.state.value.timerSettings == preset)
            check(engine!!.state.value.listenedMs < 5000)
            check(engine!!.state.value.completedFiles == 0 && engine!!.state.value.message == null)
        }
        results += "Motion lab: shake after sleep expiry resumes with the full reset preset and zero completed files"

        trace(3000)
        trace(1600, moving = true, rock = true)
        main { check(lab!!.state.value.triggers == 2 && engine!!.player.playWhenReady) }
        trace(1000)
        trace(1600, moving = true)
        await("shake pauses playing media") { !engine!!.player.playWhenReady && lab!!.state.value.triggers == 3 }
        main { check(engine!!.state.value.listenedMs > 0) }
        results += "Motion lab: another motion is ignored; the selected swing pauses playback without resetting an unfinished timer"

        main { lab!!.record() }
        trace(1300)
        trace(2400, moving = true, overlap = true)
        trace(2600)
        main {
            check(!lab!!.state.value.recording)
            val result = checkNotNull(lab!!.state.value.result)
            check(result.matches.map { it.kind }.containsAll(listOf(MotionKind.SWING, MotionKind.SHAKE_SIDEWAYS))) { "$result" }
            check(result.matches.any { it.kind == MotionKind.LIB_SHAKE }) { "Sensey did not classify the raw shake: $result" }
            check(result.matches.any { it.kind == MotionKind.LIB_PICKUP }) { "Overlapping Sensey pickup missing: $result" }
            check(motionChoices(lab!!.state.value.recent).take(lab!!.state.value.recent.size) == lab!!.state.value.recent)
            check(result.hold == "Screen facing up")
            check(lab!!.state.value.triggers == 3 && !engine!!.player.playWhenReady)
        }
        results += "Motion lab: recording lists overlapping swing/shake matches and hold orientation without controlling playback"

        main { lab!!.select(MotionKind.LIB_SHAKE); lab!!.setTesting(true) }
        trace(1600)
        trace(900, moving = true, overlap = true)
        await("Sensey shake resumes paused playback") { engine!!.player.isPlaying && lab!!.state.value.triggers == 4 }
        trace(200, moving = true, overlap = true)
        main { check(lab!!.state.value.triggers == 4) { "Sensey retriggered before cooldown" } }
        trace(3000)
        trace(900, moving = true, overlap = true)
        await("Sensey shake pauses playback") { !engine!!.player.playWhenReady && lab!!.state.value.triggers == 5 }
        results += "Sensey: released ShakeDetector toggles real playback in both directions with UI hidden and respects cooldown"

        main {
            visible = true
            lab!!.refreshEnvironment()
            check(!lab!!.holdingWakeLock && input.started)
            visible = false
            foreground = false
            lab!!.refreshEnvironment()
            check(!lab!!.state.value.testing && !lab!!.state.value.sensing && !lab!!.holdingWakeLock && !input.started)
        }
        results += "Motion lab: foreground-window expiry disarms background testing, unregisters sensors and releases its wake lock"

        main {
            visible = true
            lab!!.setTesting(true)
            lab!!.setTesting(false)
            check(!input.started && !lab!!.holdingWakeLock)
            lab!!.record()
            check(input.started)
            lab!!.cancelRecording()
            check(!input.started)
            lab!!.release()
            check(!input.started && !lab!!.holdingWakeLock)
            lab = null
        }
        results += "Motion lab: Stop, cancel recording and service cleanup all release sensor resources"
    } finally { main { lab?.release(); engine?.release() } }
}

@UnstableApi
internal fun runMotionRuleChecks(instrumentation: Instrumentation, context: Context,
    source: File, results: MutableList<String>) {
    fun main(action: () -> Unit) {
        var failure: Throwable? = null
        instrumentation.runOnMainSync { try { action() } catch (error: Throwable) { failure = error } }
        failure?.let { throw it }
    }
    val input = TraceMotionInput(context)
    val store = MotionSettingsStore(context)
    val library = Library(context)
    val offset = AtomicLong(0)
    var engine: PlaybackEngine? = null
    var lab: MotionLab? = null
    var motionHoursOpen = true
    val rule = MotionRule(MotionKind.SHAKE_SIDEWAYS, confirmation = MotionConfirmation.NONE)
    val preset = SleepSettings(minutes = 3, minuteStep = 7, fadeSeconds = 0)
    val secondFile = File(context.filesDir, "motion-second.wav").also { source.copyTo(it, overwrite = true) }
    val show = Show("motion-rule-show", "Motion rules", listOf(
        Track(source.toURI().toString(), "one.wav", emptyList()), Track(secondFile.toURI().toString(), "two.wav", emptyList())))
    fun await(label: String, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + 5000
        while (SystemClock.elapsedRealtime() < until) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            SystemClock.sleep(20)
        }
        error("Timed out: $label; ${lab?.state?.value}; ${engine?.state?.value}")
    }
    fun trace(duration: Long, moving: Boolean = false) {
        val start = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - start < duration) {
            main {
                val now = SystemClock.elapsedRealtime()
                val x = if (moving) sin((now - start) / 1000.0 * 2 * PI * 2).toFloat() else 0f
                input.send(Sensor.TYPE_ACCELEROMETER, now, MotionVector(x * 20, 0f, 9.81f))
                input.send(Sensor.TYPE_LINEAR_ACCELERATION, now, MotionVector(x * 8, 0f, 0f))
                input.send(Sensor.TYPE_GYROSCOPE, now, MotionVector(0f, 0f, 0f))
            }
            SystemClock.sleep(20)
        }
    }
    try {
        main {
            store.update(MotionPreferences(rules = listOf(rule), hours = MotionHours(0, 0)))
            check(MotionSettingsStore(context).state.value == store.state.value)
            library.saveSleep(show.id, preset)
            engine = PlaybackEngine(context, library) { SystemClock.elapsedRealtime() + offset.get() }
            engine!!.playShow(show, autoPlay = false)
            check(!engine!!.extendOrPlay() && !engine!!.player.playWhenReady)
            check(engine!!.state.value.timerSettings == preset)
            lab = MotionLab(context, engine!!, { true }, { false }, input, store, { motionHoursOpen })
            check(!input.started && !lab!!.holdingWakeLock && !engine!!.motionEligible)
            engine!!.playShow(show)
        }
        await("normal playback") { engine!!.player.isPlaying && input.started && lab!!.holdingWakeLock }
        results += "Saved motions: a newly opened paused session registers no sensors or wake lock and rejects Extend/Play"
        trace(1600); trace(1600, true)
        main { check(lab!!.state.value.triggers == 1 && engine!!.state.value.timerSettings!!.minutes == 10) }
        trace(1600, true)
        main { check(lab!!.state.value.triggers == 2 && engine!!.state.value.timerSettings!!.minutes == 17) }
        results += "Saved motions: continuous Sideways shake adds two 7-minute increments without any stillness interval"

        offset.addAndGet(17 * 60_000L)
        await("saved motion hold") { engine!!.state.value.sleepGrace }
        offset.addAndGet(5_100)
        await("saved motion sleep expiry") { !engine!!.player.playWhenReady && engine!!.state.value.listenedMs == 0L }
        main {
            check(engine!!.state.value.pausedForSleep && engine!!.motionEligible && input.started)
            engine!!.extendTimer(minutes = true)
            check(engine!!.state.value.pausedForSleep && engine!!.motionEligible)
            engine!!.armTimer()
            check(engine!!.state.value.pausedForSleep && engine!!.state.value.timerSettings == preset)
        }
        offset.addAndGet(60 * 60_000L)
        trace(3000); trace(1600, true)
        await("saved motion resumes after expiry") { engine!!.player.isPlaying && lab!!.state.value.triggers == 3 }
        main { check(engine!!.state.value.timerSettings == preset && engine!!.state.value.listenedMs < 5000) }
        results += "Saved motions: one hour after sleep expiry, shake only plays the reset 3-minute preset without extending it"
        trace(3000); trace(1600, true)
        main { check(lab!!.state.value.triggers == 4 && engine!!.state.value.timerSettings == preset.copy(minutes = 10)) }
        results += "Saved motions: extending/rearming a timer-stopped session preserves resume eligibility; the next shake while playing adds the configured increment"

        main {
            val other = show.copy(id = "motion-other-show")
            library.saveSleep(other.id, preset.copy(minuteStep = 9))
            engine!!.playShow(other)
        }
        trace(3000); trace(1600, true)
        main { check(engine!!.state.value.timerSettings!!.minutes == 12 && lab!!.state.value.triggers == 5) }
        results += "Saved motions: the same shared rule follows another show's own 9-minute increment"

        main {
            engine!!.player.pause()
            val elapsed = engine!!.state.value.listenedMs
            check(!engine!!.extendOrPlay())
            check(!MotionFeedback(context, engine!!).act(MotionAction.EXTEND_PLAY))
            check(!engine!!.player.playWhenReady && engine!!.state.value.timerSettings!!.minutes == 12)
            check(engine!!.state.value.listenedMs >= elapsed)
            check(!engine!!.motionEligible && !engine!!.state.value.pausedForSleep)
        }
        await("manual pause releases sensors immediately") { !input.started && !lab!!.holdingWakeLock }
        main {
            check(lab!!.state.value.availability == "Start playback to use motion")
            MotionAction.entries.forEach { check(!MotionFeedback(context, engine!!).act(it)) }
            motionHoursOpen = false; lab!!.refreshEnvironment()
            check(!input.started)
            motionHoursOpen = true; lab!!.refreshEnvironment()
            check(!input.started && !lab!!.holdingWakeLock)
        }
        trace(3000); trace(1600, true)
        main {
            check(!engine!!.player.playWhenReady && engine!!.state.value.timerSettings!!.minutes == 12)
            check(lab!!.state.value.triggers == 5)
            engine!!.togglePlay()
            check(engine!!.player.playWhenReady && engine!!.state.value.timerSettings!!.minutes == 12)
        }
        await("explicit Play restores sensors") { input.started && lab!!.holdingWakeLock }
        results += "Saved motions: manual pause unregisters sensors and releases wake lock, rejects every saved action regardless of hours, and only explicit Play rearms monitoring"

        main {
            library.saveSleep(show.id, preset.copy(mode = SleepMode.FIRST, files = 2, fileStep = 3))
            engine!!.playShow(show)
            engine!!.extendOrPlay()
            check(engine!!.state.value.timerSettings!!.let { it.mode == SleepMode.FIRST && it.minutes == 10 && it.files == 5 })
            engine!!.confirmationMute()
            check(engine!!.player.volume == 0f)
        }
        await("confirmation mute restores output") { engine!!.player.volume > 0f }
        main {
            check(engine!!.state.value.timerSettings!!.minutes == 10)
            engine!!.cancelTimer()
            engine!!.extendOrPlay()
            check(engine!!.state.value.timerSettings!!.let { it.mode == SleepMode.FIRST && it.minutes == 7 && it.files == 3 })
            engine!!.armTimer()
            engine!!.extendOrPlay()
        }
        results += "Saved motions: combined timers extend both increments; half-second mute restores output without altering the timer"

        main { store.update(store.state.value.copy(enabled = false)) }
        await("global switch releases resources") { !input.started && !lab!!.holdingWakeLock }
        main { check(lab!!.state.value.availability == "Motion controls off") }
        main { store.update(store.state.value.copy(enabled = true)) }
        await("global switch starts monitoring") { input.started }
        main { lab!!.setLabOpen(true) }
        await("lab suspends saved shortcuts") { !input.started }
        main { lab!!.select(MotionKind.SHAKE_SIDEWAYS); lab!!.setTesting(true) }
        trace(1600); trace(1600, true)
        await("lab test overrides Extend/Play") { !engine!!.player.playWhenReady }
        main { check(engine!!.state.value.timerSettings!!.minutes == 10) }
        results += "Saved motions: global switch releases sensors/wake lock, and the lab play/pause test takes priority over saved actions"

        main { lab!!.setTesting(false); lab!!.setLabOpen(false); motionHoursOpen = false; engine!!.player.play(); lab!!.refreshEnvironment() }
        await("night hours end releases sensors") { !input.started && !lab!!.holdingWakeLock }
        main { check(lab!!.state.value.availability.startsWith("Outside night hours")) }
        main { motionHoursOpen = true; lab!!.refreshEnvironment() }
        await("night hours begin enables shortcuts") { input.started && lab!!.holdingWakeLock }
        results += "Saved motions: night hours disarm sensors and wake lock outside the window and re-enable them inside it"

        main {
            val feedback = MotionFeedback(context, engine!!)
            check(feedback.act(MotionAction.NEXT)); check(engine!!.player.currentMediaItemIndex == 1)
            engine!!.seek(0)
            check(feedback.act(MotionAction.PREVIOUS)); check(engine!!.player.currentMediaItemIndex == 0)
            val audio = context.getSystemService(android.media.AudioManager::class.java)
            val before = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            try {
                check(feedback.act(MotionAction.VOLUME_UP))
                check(audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) >= before)
                check(feedback.act(MotionAction.VOLUME_DOWN))
            } finally { audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, before, 0) }
            store.save(rule.motion, rule.copy(action = MotionAction.NEXT, confirmation = MotionConfirmation.DOUBLE))
            check(MotionSettingsStore(context).state.value.rules.single().confirmation == MotionConfirmation.DOUBLE)
            store.remove(rule.motion)
            check(store.state.value.rules.isEmpty())
        }
        results += "Saved motions: next/previous and media volume actions execute; per-motion action/confirmation edits persist and removal works"
    } finally {
        main { lab?.release(); engine?.release(); store.update(MotionPreferences()) }
        secondFile.delete()
    }
}

/** Real flip recognition and pause ownership, including already-paused manual commands. */
@UnstableApi
internal fun runMotionFlipChecks(instrumentation: Instrumentation, context: Context,
    source: File, results: MutableList<String>) {
    fun main(action: () -> Unit) {
        var failure: Throwable? = null
        instrumentation.runOnMainSync { try { action() } catch (error: Throwable) { failure = error } }
        failure?.let { throw it }
    }
    val input = TraceMotionInput(context)
    val store = MotionSettingsStore(context)
    val library = Library(context)
    val offset = AtomicLong(0)
    val preset = SleepSettings(minutes = 3, fadeSeconds = 0)
    val show = Show("motion-flip-show", "Motion flip", listOf(Track(source.toURI().toString(), "one.wav", emptyList())))
    val rules = listOf(
        MotionRule(MotionKind.LIB_FACE_DOWN, MotionAction.PAUSE, MotionConfirmation.NONE),
        MotionRule(MotionKind.LIB_FACE_UP, MotionAction.RESUME, MotionConfirmation.NONE))
    var engine: PlaybackEngine? = null
    var lab: MotionLab? = null
    var session: MediaSession? = null
    var controller: MediaController? = null
    fun await(label: String, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + 5000
        while (SystemClock.elapsedRealtime() < until) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            SystemClock.sleep(20)
        }
        error("Timed out: $label; ${lab?.state?.value}; ${engine?.state?.value}")
    }
    fun pose(up: Boolean, duration: Long = 1800) {
        val start = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - start < duration) {
            main {
                val now = SystemClock.elapsedRealtime()
                input.send(Sensor.TYPE_ACCELEROMETER, now, MotionVector(0f, 0f, if (up) 9.81f else -9.81f))
                input.send(Sensor.TYPE_LINEAR_ACCELERATION, now, MotionVector(0f, 0f, 0f))
                input.send(Sensor.TYPE_GYROSCOPE, now, MotionVector(0f, 0f, 0f))
            }
            SystemClock.sleep(20)
        }
    }
    try {
        main {
            store.update(MotionPreferences(rules = rules, hours = MotionHours(0, 0)))
            check(MotionSettingsStore(context).state.value.rules == rules)
            library.saveSleep(show.id, preset)
            engine = PlaybackEngine(context, library) { SystemClock.elapsedRealtime() + offset.get() }
            engine!!.playShow(show)
            lab = MotionLab(context, engine!!, { true }, { false }, input, store)
        }
        await("flip playback") { engine!!.player.isPlaying && input.started }
        pose(true)
        main { check(lab!!.state.value.triggers == 0) }
        pose(false, duration = 140)
        pose(true, duration = 400)
        main { check(engine!!.player.isPlaying && lab!!.state.value.triggers == 0) }
        pose(false)
        main {
            check(!engine!!.player.playWhenReady && engine!!.state.value.pausedForMotion)
            check(engine!!.motionEligible && engine!!.state.value.motionEligible && input.started && lab!!.holdingWakeLock)
            check(!engine!!.extendOrPlay())
            check(engine!!.state.value.listenedMs > 0 && engine!!.state.value.timerSettings == preset)
        }
        pose(true)
        await("face up resumes a motion pause") { engine!!.player.isPlaying && lab!!.state.value.triggers == 2 }
        main { check(!engine!!.state.value.pausedForMotion && engine!!.state.value.listenedMs > 0) }
        results += "Flip controls: saved face-down Pause / face-up Resume survive real recognition, retain timer progress and keep background sensors/wake lock while motion-paused"

        lateinit var connection: com.google.common.util.concurrent.ListenableFuture<MediaController>
        main {
            session = MediaSession.Builder(context, engine!!.player).setId("motion-flip-test").build()
            connection = MediaController.Builder(context, session!!.token).buildAsync()
        }
        controller = connection.get(5, TimeUnit.SECONDS)
        pose(false)
        main { check(engine!!.state.value.pausedForMotion); controller!!.pause() }
        await("manual Pause cancels motion resume") { !input.started && !lab!!.holdingWakeLock }
        pose(true)
        main {
            check(!engine!!.resumeFromMotion() && !engine!!.player.playWhenReady && !engine!!.motionEligible)
            check(!engine!!.state.value.pausedForMotion && lab!!.state.value.triggers == 3)
        }
        results += "Flip controls: real MediaController Pause while already motion-paused cancels face-up resume and releases sensors/wake lock"

        main { engine!!.player.play() }
        await("explicit Play") { engine!!.player.isPlaying && input.started }
        pose(false)
        main { check(engine!!.player.playWhenReady && lab!!.state.value.triggers == 3) }
        pose(true)
        main { check(engine!!.player.playWhenReady && lab!!.state.value.triggers == 3) }
        results += "Flip controls: starting sensors face-down establishes a baseline; face-up during playback has no effect"

        pose(false)
        main {
            check(engine!!.state.value.pausedForMotion)
            engine!!.player.playWhenReady = false
            check(!engine!!.resumeFromMotion() && !engine!!.state.value.pausedForMotion)
            engine!!.player.play()
            check(engine!!.pauseFromMotion())
            engine!!.player.stop()
            check(!engine!!.resumeFromMotion() && !engine!!.motionEligible)
            engine!!.player.play()
        }
        await("Play after Stop") { engine!!.player.isPlaying }
        results += "Flip controls: explicit setPlayWhenReady(false) and Stop also revoke motion resume; explicit Play still works"

        main {
            engine!!.setTimerTime(1000)
            offset.addAndGet(2000)
            check(!engine!!.pauseFromMotion() && engine!!.state.value.pausedForSleep)
        }
        await("flip sleep expiry") { engine!!.state.value.pausedForSleep && !engine!!.player.playWhenReady }
        pose(false)
        pose(true)
        main {
            check(!engine!!.player.playWhenReady && engine!!.state.value.pausedForSleep && !engine!!.state.value.pausedForMotion)
            check(!engine!!.pauseFromMotion() && !engine!!.resumeFromMotion())
            engine!!.armTimer()
            check(!engine!!.resumeFromMotion() && engine!!.state.value.timerSettings == preset)
            check(engine!!.extendOrPlay())
        }
        await("existing Extend/Play after expiry") { engine!!.player.isPlaying }
        results += "Flip controls: face-down/up after timer expiry cannot restart playback, including after timer reset; existing Extend/Play retains its separate expiry-resume behavior"

        main {
            check(engine!!.pauseFromMotion())
            engine!!.playShow(show.copy(id = "motion-flip-other"), autoPlay = false)
            check(!engine!!.resumeFromMotion() && !engine!!.state.value.pausedForMotion)
        }
        results += "Flip controls: selecting a different paused book clears motion resume ownership"
    } finally { main { controller?.release(); session?.release(); lab?.release(); engine?.release(); store.update(MotionPreferences()) } }
}

private class TraceMotionInput(context: Context) : MotionSensorInput {
    private val manager = context.getSystemService(SensorManager::class.java)
    // SensorEvent has no public constructor. Reflection is confined to the instrumentation fixture.
    private val eventConstructor = SensorEvent::class.java.getDeclaredConstructor(Int::class.javaPrimitiveType).apply { isAccessible = true }
    private var recognized: ((MotionKind, Long) -> Unit)? = null
    private var classifier: SenseyMotionClassifier? = null
    override val capabilities = MotionSensors(acceleration = true, rotation = true, linear = true)
    var started = false
        private set
    private var reading: ((Int, Long, MotionVector) -> Unit)? = null
    override fun start(reading: (Int, Long, MotionVector) -> Unit, recognized: (MotionKind, Long) -> Unit,
        sensitivity: MotionSensitivity): MotionSensors {
        this.reading = reading
        this.recognized = recognized
        resetClassifier(sensitivity)
        started = true
        return capabilities
    }
    override fun resetClassifier(sensitivity: MotionSensitivity) {
        classifier = recognized?.let { SenseyMotionClassifier(sensitivity, it) }
    }
    override fun stop() { reading = null; started = false; recognized = null; classifier = null }
    fun send(type: Int, timeMs: Long, value: MotionVector) {
        reading?.invoke(type, timeMs, value)
        if (!started) return
        val event = eventConstructor.newInstance(3)
        event.sensor = checkNotNull(manager.getDefaultSensor(type))
        event.timestamp = timeMs * 1_000_000
        event.values[0] = value.x; event.values[1] = value.y; event.values[2] = value.z
        classifier?.accept(event)
    }
}

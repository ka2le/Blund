package dev.kalle.bedtime

import android.content.Context
import android.hardware.Sensor
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

data class MotionLabState(
    val available: Set<MotionKind> = emptySet(),
    val selected: MotionKind = MotionKind.SWING,
    val sensitivity: MotionSensitivity = MotionSensitivity.NORMAL,
    val testing: Boolean = false,
    val sensing: Boolean = false,
    val ready: Boolean = false,
    val recording: Boolean = false,
    val settling: Boolean = false,
    val secondsLeft: Int = 0,
    val result: MotionRecording? = null,
    val lastMatches: List<MotionMatch> = emptyList(),
    val recent: List<MotionKind> = emptyList(),
    val triggers: Int = 0,
    val lastAction: String? = null,
    val notice: String? = null,
    val filteredAcceleration: Boolean = false,
    val availability: String = uiText("Connecting to motion controls…", "Ansluter till rörelsestyrning…"),
)

/** Owned by PlaybackService, so the lab works with the activity closed and the player paused. */
@UnstableApi
class MotionLab internal constructor(
    context: Context,
    private val engine: PlaybackEngine,
    private val foreground: () -> Boolean,
    private val visible: () -> Boolean,
    private val input: MotionSensorInput = AndroidMotionSensorInput(context),
    private val settings: MotionSettingsStore = MotionSettingsStore(context),
    private val inMotionHours: () -> Boolean = { settings.state.value.hours.containsNow() },
) {
    private val feedback = MotionFeedback(context, engine)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var labOpen = false
    private val wakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Blund:MotionLab").apply { setReferenceCounted(false) }
    private val handler = Handler(Looper.getMainLooper())
    private val window = MotionWindow()
    private val gravity = MotionGravityFilter()
    private val latch = MotionLatch()
    private val _state = MutableStateFlow(MotionLabState(
        available = input.capabilities.motions,
        filteredAcceleration = !input.capabilities.linear,
    ))
    val state = _state.asStateFlow()
    private var running = false
    private var registeredLinear = false
    private var lastAcceleration = Long.MIN_VALUE
    private var lastRotation = Long.MIN_VALUE
    private var startedAt = 0L
    private var lastWakeAcquire = 0L
    private var recordStart: Long? = null
    private var recordHold = uiText("Hold not measured", "Greppet har inte mätts")
    private val recordedMatches = mutableMapOf<MotionKind, MotionMatch>()
    private val libraryMatches = linkedMapOf<MotionKind, Long>()
    private var released = false

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            if (!released && (_state.value.testing || _state.value.recording || rulesConfigured()))
                handler.postDelayed(this, if (running) 100 else 1000)
        }
    }

    init {
        scope.launch { settings.state.collect { resetRecognition(); refreshEnvironment() } }
        scope.launch {
            engine.state.map { engine.motionEligible }.distinctUntilChanged().collect {
                // A motion can itself change playback. Refresh after that action finishes, rather
                // than recursively running another recognition tick inside the current one.
                handler.post { refreshEnvironment() }
            }
        }
    }

    private fun rulesConfigured() = settings.state.value.let { it.enabled && it.rules.any { rule -> rule.enabled } }
    private fun sensitivity() = if (_state.value.testing || _state.value.recording) _state.value.sensitivity
        else settings.state.value.sensitivity

    fun setLabOpen(open: Boolean) { labOpen = open; resetRecognition(); refreshEnvironment() }
    fun previewConfirmation(value: MotionConfirmation) { resetRecognition(); feedback.confirm(value) }

    fun select(kind: MotionKind) {
        if (_state.value.recording) return
        _state.value = _state.value.copy(selected = kind, testing = false, ready = false, notice = null, lastMatches = emptyList())
        resetRecognition()
    }

    fun sensitivity(value: MotionSensitivity) {
        if (_state.value.recording) return
        _state.value = _state.value.copy(sensitivity = value, ready = false, lastMatches = emptyList())
        resetRecognition()
    }

    fun setTesting(enabled: Boolean) {
        if (enabled && (_state.value.selected !in _state.value.available || engine.player.mediaItemCount == 0)) {
            _state.value = _state.value.copy(notice = uiText("Open a book/show with an available motion first.", "Öppna först en bok eller serie med en tillgänglig rörelse."))
            return
        }
        _state.value = _state.value.copy(testing = enabled, ready = false, notice = null)
        resetRecognition()
        refreshEnvironment()
    }

    fun record() {
        if (_state.value.available.isEmpty() || released) return
        recordStart = SystemClock.elapsedRealtime()
        recordedMatches.clear()
        _state.value = _state.value.copy(recording = true, settling = true, secondsLeft = 1, result = null, notice = null)
        resetRecognition()
        refreshEnvironment()
    }

    fun cancelRecording() {
        recordStart = null
        recordedMatches.clear()
        _state.value = _state.value.copy(recording = false, settling = false, secondsLeft = 0)
        resetRecognition()
        refreshEnvironment()
    }

    private fun resetRecognition() {
        window.clear()
        libraryMatches.clear()
        input.resetClassifier(sensitivity())
        latch.reset(SystemClock.elapsedRealtime())
    }

    private fun startSensors(now: Long): Boolean {
        val registered = input.start(::onReading, { kind, time -> libraryMatches[kind] = time }, sensitivity())
        registeredLinear = registered.linear
        running = registered.acceleration || registered.rotation
        if (!running) input.stop()
        startedAt = now
        gravity.reset()
        resetRecognition()
        _state.value = _state.value.copy(sensing = running, available = registered.motions,
            availability = if (!running) uiText("Sensors could not start · open Motion lab", "Sensorerna kunde inte starta · öppna Rörelselabb") else _state.value.availability,
            filteredAcceleration = !registeredLinear,
            notice = if (!running) uiText("Motion sensors could not start.", "Det gick inte att starta rörelsesensorerna.") else null)
        return running
    }

    private fun stopSensors() {
        if (running) input.stop()
        running = false
        registeredLinear = false
        lastAcceleration = Long.MIN_VALUE
        lastRotation = Long.MIN_VALUE
        if (wakeLock.isHeld) wakeLock.release()
        _state.value = _state.value.copy(sensing = false, ready = false)
        window.clear()
        libraryMatches.clear()
    }

    private fun tick() {
        if (released) return
        val now = SystemClock.elapsedRealtime()
        val inForeground = foreground()
        val appVisible = visible()
        var current = _state.value
        if (!appVisible && !inForeground && (current.testing || current.recording)) {
            recordStart = null
            current = current.copy(testing = false, recording = false, settling = false, secondsLeft = 0,
                notice = uiText("Background test ended. Reopen Blund to test again.", "Bakgrundstestet har avslutats. Öppna Blund igen för att testa på nytt."))
            _state.value = current
        }
        val normal = rulesConfigured() && inMotionHours() && !labOpen && !current.testing && !current.recording && inForeground &&
            engine.motionEligible
        val configured = settings.state.value
        val availability = when {
            current.testing -> uiText("Lab test running", "Test pågår i labbet")
            current.recording -> uiText("Recording in Motion lab", "Spelar in i Rörelselabb")
            !configured.enabled -> uiText("Motion controls off", "Rörelsestyrning av")
            configured.rules.none { it.enabled } -> uiText("No motions enabled", "Inga rörelser är aktiverade")
            labOpen -> uiText("Paused while Motion lab is open", "Pausad medan Rörelselabb är öppet")
            !inMotionHours() -> (if (AppLanguage.swedish) "Utanför nattiden · ${clockTimeLabel(configured.hours.start)}–${clockTimeLabel(configured.hours.end)}" else "Outside night hours · ${clockTimeLabel(configured.hours.start)}–${clockTimeLabel(configured.hours.end)}")
            engine.player.mediaItemCount == 0 -> uiText("Open a series to use motion", "Öppna en serie för att använda rörelsestyrning")
            configured.rules.none { it.enabled && it.motion in current.available } -> uiText("Sensors unavailable · open Motion lab", "Sensorer saknas · öppna Rörelselabb")
            engine.state.value.problem != null -> uiText("Playback unavailable · open series", "Uppspelning är inte tillgänglig · öppna en serie")
            !engine.motionEligible -> uiText("Start playback to use motion", "Starta uppspelningen för att använda rörelsestyrning")
            !inForeground -> uiText("Motion service inactive · open Motion lab", "Rörelsetjänsten är inaktiv · öppna Rörelselabb")
            else -> uiText("Starting motion sensors…", "Startar rörelsesensorer…")
        }
        current = current.copy(availability = availability)
        _state.value = current
        if (!current.testing && !current.recording && !normal) { stopSensors(); return }
        if (!running && !startSensors(now)) {
            recordStart = null
            _state.value = _state.value.copy(testing = false, recording = false)
            return
        }
        // Non-wake-up gyroscopes cannot wake a sleeping CPU. This timed, renewable lock is
        // held only while monitoring in a foreground media or scheduled motion service.
        if (!appVisible && inForeground) {
            if (!wakeLock.isHeld || now - lastWakeAcquire >= 30_000) {
                wakeLock.acquire(60_000)
                lastWakeAcquire = now
            }
        } else if (wakeLock.isHeld) wakeLock.release()

        current = _state.value
        val libraryHits = libraryMatches.entries.filter { now - it.value in 0..500 }
            .sortedByDescending { it.value }.map { MotionMatch(it.key, 0, 0f, 1f) }
        libraryMatches.clear()
        if (current.testing && (engine.player.mediaItemCount == 0 || current.selected !in current.available)) {
            _state.value = current.copy(testing = false, ready = false, notice = uiText("Playback or the selected sensor is unavailable.", "Uppspelningen eller den valda sensorn är inte tillgänglig."))
            if (!current.recording) stopSensors()
            return
        }
        val recordingSince = recordStart
        if (recordingSince != null) {
            val elapsed = now - recordingSince
            if (elapsed < 1000) {
                window.clear()
                recordHold = motionHold(gravity.gravity)
                return
            }
            val matches = libraryHits + window.matches(now, current.sensitivity)
            current = current.copy(recent = recentMotions(matches.map { it.kind }, current.recent))
            matches.forEach { match ->
                if (match.strength > (recordedMatches[match.kind]?.strength ?: 0f)) recordedMatches[match.kind] = match
            }
            if (elapsed >= 6000) {
                recordStart = null
                _state.value = current.copy(recording = false, settling = false, secondsLeft = 0,
                    result = MotionRecording(recordedMatches.values.sortedByDescending { it.strength }, recordHold))
                resetRecognition()
            } else _state.value = current.copy(settling = false, secondsLeft = ((6000 - elapsed + 999) / 1000).toInt())
            return
        }
        val targets = if (current.testing) listOf(current.selected) else
            settings.state.value.rules.filter { it.enabled && it.motion in current.available }.map { it.motion }
        if (targets.isEmpty()) {
            _state.value = current.copy(availability = uiText("Sensors unavailable · open Motion lab", "Sensorer saknas · öppna Rörelselabb"))
            stopSensors()
            return
        }
        val fresh = targets.any { now - (if (it.rotation) lastRotation else lastAcceleration) in 0..500 }
        if (!fresh) {
            latch.reset(now)
            _state.value = current.copy(ready = false,
                availability = uiText("Waiting for sensor data · open Motion lab", "Väntar på sensordata · öppna Rörelselabb"),
                notice = if (now - startedAt > 3000) uiText("Waiting for sensor data. Check that phone sensors are enabled.", "Väntar på sensordata. Kontrollera att telefonens sensorer är aktiverade.") else null)
            return
        }
        latch.advance(now)
        val matches = libraryHits + window.matches(now, sensitivity())
        var action = current.lastAction
        var triggers = current.triggers
        val rule = if (normal) matchingMotionRule(settings.state.value.rules, matches) else null
        val matched = if (current.testing) matches.any { it.kind == current.selected } else rule != null
        if (latch.take(now, matched)) {
            window.clear()
            libraryMatches.clear()
            if (current.testing) {
                action = if (engine.player.playWhenReady) uiText("Paused", "Pausad") else uiText("Play requested", "Uppspelning begärd")
                engine.togglePlay()
                triggers++
            } else if (rule != null && feedback.act(rule.action)) {
                feedback.confirm(rule.confirmation)
                action = rule.action.label
                triggers++
            }
        }
        _state.value = current.copy(ready = latch.armed, triggers = triggers, lastAction = action, notice = null,
            availability = if (current.testing) uiText("Lab test running", "Test pågår i labbet") else uiText("Listening for motion", "Väntar på rörelse"),
            recent = recentMotions(matches.map { it.kind }, current.recent),
            lastMatches = matches.ifEmpty { current.lastMatches })
    }

    private fun onReading(type: Int, time: Long, value: MotionVector) {
        if (!running || released) return
        // Never interpret a delayed batch delivered after sleep as a new gesture.
        val now = SystemClock.elapsedRealtime()
        if (now - time !in 0..500) return
        when (type) {
            Sensor.TYPE_ACCELEROMETER -> {
                val acceleration = gravity.add(time, value)
                if (!registeredLinear) {
                    window.add(time, acceleration, angular = false)
                    lastAcceleration = time
                }
            }
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                window.add(time, value, angular = false)
                lastAcceleration = time
            }
            Sensor.TYPE_GYROSCOPE -> {
                window.add(time, value, angular = true)
                lastRotation = time
            }
        }
    }

    fun release() {
        released = true
        scope.cancel()
        handler.removeCallbacks(ticker)
        stopSensors()
        _state.value = _state.value.copy(testing = false, recording = false)
    }

    internal val holdingWakeLock: Boolean get() = wakeLock.isHeld
    fun refreshEnvironment() {
        handler.removeCallbacks(ticker)
        if (!released) ticker.run()
    }
}

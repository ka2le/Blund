package dev.kalle.bedtime

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/** Phone axes are fixed to the hardware; rotating the phone never rotates these labels. */
enum class MotionKind(private val labelEn: String, private val hintEn: String, val rotation: Boolean, val axis: Int,
    val library: Boolean = false) {
    LIB_SHAKE("Shake", "Shake the phone, then let it settle.", false, 0, true),
    LIB_CHOP("Chop", "Make a sharp diagonal chopping movement, then stop.", false, 0, true),
    LIB_WRIST_TWIST("Wrist twist", "Twist your wrist sharply, then return and stop.", false, 0, true),
    LIB_SCOOP("Scoop", "Make a diagonal scooping movement.", false, 0, true),
    LIB_PICKUP("Pick up", "Lift the phone. This broad detector can also match other movements.", false, 0, true),
    LIB_FACE_UP("Flip face up", "Turn the screen to face up.", false, 0, true),
    LIB_FACE_DOWN("Flip face down", "Hold the screen nearly flat, facing down, for ¼ second.", false, 0, true),
    LIB_TILT_X_POS("Rock forward", "Rotate positively around the phone’s short axis.", true, 0, true),
    LIB_TILT_X_NEG("Rock backward", "Rotate negatively around the phone’s short axis.", true, 0, true),
    LIB_TILT_Y_POS("Tilt left edge", "Rotate positively around the phone’s long axis.", true, 1, true),
    LIB_TILT_Y_NEG("Tilt right edge", "Rotate negatively around the phone’s long axis.", true, 1, true),
    LIB_TILT_Z_POS("Turn counterclockwise", "Sweep the camera end counterclockwise in the screen’s plane.", true, 2, true),
    LIB_TILT_Z_NEG("Turn clockwise", "Sweep the camera end clockwise in the screen’s plane.", true, 2, true),
    SWING("Side-to-side swing", "Hold near the charging port and sweep the camera end left–right in the screen’s plane.", true, 2),
    ROCK("Forward–back rock", "Tip the camera end toward and away from you.", true, 0),
    TWIST("Long-axis twist", "Turn the left and right edges alternately toward you.", true, 1),
    SHAKE_SIDEWAYS("Sideways shake", "Slide the whole phone between its left and right edges.", false, 0),
    SHAKE_LENGTHWISE("Lengthwise shake", "Move the whole phone between its charging and camera ends.", false, 1),
    SHAKE_DEPTH("Toward–away shake", "Move the whole phone perpendicular to its screen.", false, 2);

    val label: String get() = enumText(labelEn)
    val hint: String get() = enumText(hintEn)
}

enum class MotionSensitivity(private val labelEn: String, val thresholdScale: Float) {
    GENTLE("Gentle", 0.65f), NORMAL("Normal", 1f), FIRM("Firm", 1.4f);

    val label: String get() = enumText(labelEn)
}

data class MotionVector(val x: Float, val y: Float, val z: Float) {
    operator fun get(axis: Int): Float = when (axis) { 0 -> x; 1 -> y; else -> z }
    val magnitude: Float get() = sqrt(x * x + y * y + z * z)
}

data class MotionPoint(val timeMs: Long, val value: MotionVector)
data class MotionMatch(val kind: MotionKind, val reversals: Int, val peak: Float, val strength: Float)
data class MotionRecording(val matches: List<MotionMatch>, val hold: String)

/** Most recently observed kinds first; preserve the order of simultaneous matches. */
fun recentMotions(seen: List<MotionKind>, previous: List<MotionKind>): List<MotionKind> =
    (seen + previous).distinct()

fun motionChoices(recent: List<MotionKind>): List<MotionKind> =
    (recent + MotionKind.entries).distinct()

/** At rest the accelerometer measures gravity. Check the whole vector, including on
 * phones without a gyroscope or linear acceleration sensor. */
internal class SteadyFaceDown {
    private var anchor: MotionVector? = null
    private var since = 0L
    private var last = 0L

    fun interrupt() { anchor = null }

    fun sample(time: Long, value: MotionVector): Boolean {
        val magnitude = value.magnitude
        if (magnitude !in 9.0f..10.6f || -value.z < magnitude * COS_20_DEGREES) {
            interrupt()
            return false
        }
        val start = anchor
        if (start == null || time - last !in 0..100 ||
            MotionVector(value.x - start.x, value.y - start.y, value.z - start.z).magnitude > 0.8f) {
            since = time
            anchor = value
        }
        last = time
        return time - since >= 250
    }

    private companion object { const val COS_20_DEGREES = 0.9396926f }
}

/** Gravity removal fallback for phones without a software linear-acceleration sensor. */
class MotionGravityFilter {
    var gravity: MotionVector? = null
        private set
    private var previousMs: Long? = null

    fun add(timeMs: Long, raw: MotionVector): MotionVector {
        val old = gravity
        val dt = previousMs?.let { timeMs - it }
        val next = if (old == null || dt == null || dt !in 1..250) raw else {
            val alpha = exp(-dt.toFloat() / 350f)
            MotionVector(alpha * old.x + (1 - alpha) * raw.x,
                alpha * old.y + (1 - alpha) * raw.y, alpha * old.z + (1 - alpha) * raw.z)
        }
        gravity = next
        previousMs = timeMs
        return MotionVector(raw.x - next.x, raw.y - next.y, raw.z - next.z)
    }

    fun reset() { gravity = null; previousMs = null }
}

fun motionHold(gravity: MotionVector?): String = when {
    gravity == null || gravity.magnitude !in 7f..12f -> uiText("Hold not measured", "Greppet har inte mätts")
    abs(gravity.z) > gravity.magnitude * 0.75f -> if (gravity.z > 0) uiText("Screen facing up", "Skärmen uppåt") else uiText("Screen facing down", "Skärmen nedåt")
    abs(gravity.y) > abs(gravity.x) -> if (gravity.y > 0) uiText("Camera end up", "Kameraänden uppåt") else uiText("Camera end down", "Kameraänden nedåt")
    else -> uiText("Held on its side", "På högkant")
}

/** A repeatable gesture needs three substantial alternating strokes, not a pickup or one turn. */
class MotionWindow {
    private val acceleration = ArrayDeque<MotionPoint>()
    private val rotation = ArrayDeque<MotionPoint>()

    fun add(timeMs: Long, value: MotionVector, angular: Boolean) {
        if (!value.x.isFinite() || !value.y.isFinite() || !value.z.isFinite()) return
        val points = if (angular) rotation else acceleration
        if (points.lastOrNull()?.let { timeMs <= it.timeMs || timeMs - it.timeMs > 250 } == true) points.clear()
        points.addLast(MotionPoint(timeMs, value))
        while (points.firstOrNull()?.let { timeMs - it.timeMs > WINDOW_MS } == true) points.removeFirst()
    }

    fun matches(nowMs: Long, sensitivity: MotionSensitivity): List<MotionMatch> = MotionKind.entries.filterNot { it.library }.mapNotNull { kind ->
        val points = (if (kind.rotation) rotation else acceleration).filter { nowMs - it.timeMs in 0..WINDOW_MS }
        match(kind, points, sensitivity.thresholdScale, nowMs)
    }.sortedByDescending { it.strength }

    fun clear() { acceleration.clear(); rotation.clear() }

    private data class Stroke(val sign: Int, val start: Long, var end: Long,
        var activeMs: Long = 0, var impulse: Float = 0f, var peak: Float = 0f)

    private fun match(kind: MotionKind, points: List<MotionPoint>, scale: Float, nowMs: Long): MotionMatch? {
        val threshold = (if (kind.rotation) 1.25f else 4f) * scale
        val minImpulse = (if (kind.rotation) 0.16f else 0.35f) * scale
        val strokes = mutableListOf<Stroke>()
        var current: Stroke? = null
        var previousMs: Long? = null
        for (point in points) {
            val value = point.value[kind.axis]
            val sign = when { value >= threshold -> 1; value <= -threshold -> -1; else -> 0 }
            val dt = previousMs?.let { point.timeMs - it } ?: 0L
            previousMs = point.timeMs
            if (sign == 0) continue
            var stroke = current
            if (stroke == null || sign != stroke.sign || point.timeMs - stroke.end > 200) {
                stroke = Stroke(sign, point.timeMs, point.timeMs)
                strokes += stroke
                current = stroke
            } else if (dt in 1..80) {
                stroke.activeMs += dt
                stroke.impulse += abs(value) * dt / 1000f
            }
            stroke.end = point.timeMs
            stroke.peak = maxOf(stroke.peak, abs(value))
        }
        var run = 0
        var best = 0
        var peak = 0f
        var impulse = 0f
        var matchedAt: Long? = null
        var previous: Stroke? = null
        for (stroke in strokes) {
            if (stroke.activeMs < 60 || stroke.impulse < minImpulse) {
                run = 0; previous = null
                continue
            }
            run = if (previous?.let { it.sign != stroke.sign && stroke.start - it.end <= 400 } == true) run + 1 else 1
            previous = stroke
            best = maxOf(best, run)
            if (run >= 3) matchedAt = stroke.end
            peak = maxOf(peak, stroke.peak)
            impulse += stroke.impulse
        }
        // Keep collecting throughout cooldown, but only act on motion that is still happening.
        return if (best >= 3 && matchedAt?.let { nowMs - it in 0..200 } == true)
            MotionMatch(kind, best - 1, peak, impulse / minImpulse) else null
    }

    companion object { const val WINDOW_MS = 1800L }
}

/** Time-only cooldown: repeated or continuous motion can trigger every 1.5 seconds. */
class MotionLatch {
    var armed = false
        private set
    private var notBefore = 0L

    fun reset(nowMs: Long) { armed = false; notBefore = nowMs + 1000 }

    fun advance(nowMs: Long): Boolean {
        if (armed) return false
        if (nowMs >= notBefore) {
            armed = true
            return true
        }
        return false
    }

    fun take(nowMs: Long, matched: Boolean): Boolean {
        if (!armed || !matched) return false
        armed = false
        notBefore = nowMs + 1500
        return true
    }
}

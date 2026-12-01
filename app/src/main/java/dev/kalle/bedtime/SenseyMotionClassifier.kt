package dev.kalle.bedtime

import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.os.SystemClock
import com.github.nisrulz.sensey.*

/** Feed the released Sensey detectors through the same sensor subscription as the motion lab.
 * No Activity lifecycle binding: the playback service owns registration and cleanup. */
internal class SenseyMotionClassifier(
    sensitivity: MotionSensitivity,
    private val recognized: (MotionKind, Long) -> Unit,
) {
    private var eventTime = 0L
    private var face: MotionKind? = null
    private fun hit(kind: MotionKind) = recognized(kind, eventTime)
    private fun flip(kind: MotionKind) {
        // Sensey reports the initial pose too; establish a baseline without calling it a gesture.
        if (face != null && face != kind) hit(kind)
        face = kind
    }
    private val scale = sensitivity.thresholdScale
    private val detectors: List<SensorEventListener> = listOf<SensorEventListener>(
        ShakeDetector(3f * scale, 700, object : ShakeDetector.ShakeListener {
            override fun onShakeDetected() = hit(MotionKind.LIB_SHAKE)
            override fun onShakeStopped() = Unit
        }),
        ChopDetector(35f * scale, 700) { hit(MotionKind.LIB_CHOP) },
        WristTwistDetector(15f * scale, 1000) { hit(MotionKind.LIB_WRIST_TWIST) },
        ScoopDetector(15f * scale) { hit(MotionKind.LIB_SCOOP) },
        PickupDeviceDetector(object : PickupDeviceDetector.PickupDeviceListener {
            override fun onDevicePickedUp() = hit(MotionKind.LIB_PICKUP)
            override fun onDevicePutDown() = Unit
        }),
        FlipDetector(object : FlipDetector.FlipListener {
            override fun onFaceDown() = flip(MotionKind.LIB_FACE_DOWN)
            override fun onFaceUp() = flip(MotionKind.LIB_FACE_UP)
        }),
        TiltDirectionDetector(object : TiltDirectionDetector.TiltDirectionListener {
            override fun onTiltInAxisX(direction: Int) = hit(if (direction == 1) MotionKind.LIB_TILT_X_POS else MotionKind.LIB_TILT_X_NEG)
            override fun onTiltInAxisY(direction: Int) = hit(if (direction == 1) MotionKind.LIB_TILT_Y_POS else MotionKind.LIB_TILT_Y_NEG)
            override fun onTiltInAxisZ(direction: Int) = hit(if (direction == 1) MotionKind.LIB_TILT_Z_POS else MotionKind.LIB_TILT_Z_NEG)
        }),
    )

    fun accept(event: SensorEvent) {
        eventTime = event.timestamp / 1_000_000
        if (SystemClock.elapsedRealtime() - eventTime !in 0..500 || event.values.take(3).any { !it.isFinite() }) return
        detectors.forEach { it.onSensorChanged(event) }
    }
}

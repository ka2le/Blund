package dev.kalle.bedtime

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper

internal data class MotionSensors(val acceleration: Boolean, val rotation: Boolean, val linear: Boolean) {
    val motions: Set<MotionKind> get() = MotionKind.entries.filter { if (it.rotation) rotation else acceleration }.toSet()
}

internal interface MotionSensorInput {
    val capabilities: MotionSensors
    fun start(reading: (Int, Long, MotionVector) -> Unit, recognized: (MotionKind, Long) -> Unit,
        sensitivity: MotionSensitivity): MotionSensors
    fun resetClassifier(sensitivity: MotionSensitivity)
    fun stop()
}

/** The only hardware adapter. Detection and playback share this path with recorded test traces. */
internal class AndroidMotionSensorInput(context: Context) : MotionSensorInput, SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val accelerometer = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope = manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val linear = manager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    override val capabilities = MotionSensors(accelerometer != null, gyroscope != null, linear != null)
    private var reading: ((Int, Long, MotionVector) -> Unit)? = null
    private var recognized: ((MotionKind, Long) -> Unit)? = null
    private var classifier: SenseyMotionClassifier? = null

    override fun start(reading: (Int, Long, MotionVector) -> Unit, recognized: (MotionKind, Long) -> Unit,
        sensitivity: MotionSensitivity): MotionSensors {
        this.reading = reading
        this.recognized = recognized
        resetClassifier(sensitivity)
        val handler = Handler(Looper.getMainLooper())
        return try {
            val acceleration = accelerometer?.let { manager.registerListener(this, it, SAMPLE_US, handler) } == true
            val rotation = gyroscope?.let { manager.registerListener(this, it, SAMPLE_US, handler) } == true
            val hasLinear = acceleration && linear?.let { manager.registerListener(this, it, SAMPLE_US, handler) } == true
            MotionSensors(acceleration, rotation, hasLinear)
        } catch (_: RuntimeException) {
            stop()
            MotionSensors(false, false, false)
        }
    }

    override fun resetClassifier(sensitivity: MotionSensitivity) {
        classifier = recognized?.let { SenseyMotionClassifier(sensitivity, it) }
    }

    override fun stop() { manager.unregisterListener(this); reading = null; recognized = null; classifier = null }

    override fun onSensorChanged(event: SensorEvent) {
        reading?.invoke(event.sensor.type, event.timestamp / 1_000_000,
            MotionVector(event.values[0], event.values[1], event.values[2]))
        classifier?.accept(event)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    companion object { private const val SAMPLE_US = 20_000 }
}

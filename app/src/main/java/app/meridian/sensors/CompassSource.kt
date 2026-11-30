package app.meridian.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class CompassAccuracy(val label: String) { UNRELIABLE("UNRELIABLE"), LOW("LOW"), MEDIUM("MEDIUM"), HIGH("HIGH") }

enum class HeadingSource(val label: String) { ROTATION_VECTOR("FUSED MAG+ACC+GYRO"), ACCEL_MAG("MAG+ACC") }

data class CompassReading(
    /** Magnetic heading of the top edge of the phone (or its back when held upright), 0..360. */
    val magneticHeading: Double,
    val accuracy: CompassAccuracy,
    /** Estimated heading error in degrees when the sensor reports one. */
    val headingErrorDeg: Double?,
    /** Total magnetic field strength in µT; Earth's field is 25–65 µT. */
    val fieldStrength: Float?,
    val pitch: Double,
    val roll: Double,
    val upright: Boolean,
    val source: HeadingSource,
) {
    val interference: Boolean get() = fieldStrength?.let { it < 22f || it > 70f } ?: false
}

/**
 * Real heading from the device's sensors: the fused rotation-vector sensor (magnetometer,
 * accelerometer and gyroscope) when present, otherwise raw accelerometer + magnetometer.
 * Output is smoothed on the unit circle so it never jumps when crossing north.
 */
class CompassSource(context: Context) {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotation = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magnet = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    val available: Boolean get() = magnet != null && (rotation != null || accel != null)

    fun readings(): Flow<CompassReading> = callbackFlow {
        if (!available) {
            close(); return@callbackFlow
        }
        val useFused = rotation != null
        val r = FloatArray(9)
        val remapped = FloatArray(9)
        val orientation = FloatArray(3)
        val gravity = FloatArray(3)
        val geomag = FloatArray(3)
        var haveG = false
        var haveM = false
        var accuracy = CompassAccuracy.UNRELIABLE
        var field: Float? = null
        var sinS = 0.0
        var cosS = 1.0
        var initialised = false
        var errorDeg: Double? = null
        var lastEmit = 0L

        fun emit(timestampNs: Long) {
            val upright: Boolean
            // Check the pitch first, then remap so the heading follows the camera when upright.
            SensorManager.getOrientation(r, orientation)
            val pitch = Math.toDegrees(orientation[1].toDouble())
            val roll = Math.toDegrees(orientation[2].toDouble())
            upright = abs(pitch) > 55
            val src = if (upright) {
                SensorManager.remapCoordinateSystem(r, SensorManager.AXIS_X, SensorManager.AXIS_Z, remapped)
                SensorManager.getOrientation(remapped, orientation)
                orientation[0]
            } else {
                orientation[0]
            }
            val az = src.toDouble()
            if (!initialised) {
                sinS = sin(az); cosS = cos(az); initialised = true
            } else {
                // Exponential smoothing on the unit circle; alpha adapts so fast turns don't lag.
                val delta = abs(atan2(sin(az - atan2(sinS, cosS)), cos(az - atan2(sinS, cosS))))
                val alpha = if (delta > 0.35) 0.45 else 0.15
                sinS += alpha * (sin(az) - sinS)
                cosS += alpha * (cos(az) - cosS)
            }
            if (timestampNs - lastEmit < 16_000_000L) return // ~60 Hz cap
            lastEmit = timestampNs
            val heading = (Math.toDegrees(atan2(sinS, cosS)) + 360) % 360
            trySend(
                CompassReading(
                    heading, accuracy, errorDeg, field, pitch, roll, upright,
                    if (useFused) HeadingSource.ROTATION_VECTOR else HeadingSource.ACCEL_MAG,
                ),
            )
        }

        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                when (e.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR -> {
                        SensorManager.getRotationMatrixFromVector(r, e.values)
                        // values[4] is the estimated heading accuracy in radians, -1 if unavailable.
                        errorDeg = e.values.getOrNull(4)?.takeIf { it > 0 }?.let { Math.toDegrees(it.toDouble()) }
                        emit(e.timestamp)
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        lowPass(e.values, gravity, 0.2f); haveG = true
                        if (!useFused && haveM && SensorManager.getRotationMatrix(r, null, gravity, geomag)) emit(e.timestamp)
                    }
                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        field = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
                        if (!useFused) {
                            lowPass(e.values, geomag, 0.3f); haveM = true
                            if (haveG && SensorManager.getRotationMatrix(r, null, gravity, geomag)) emit(e.timestamp)
                        }
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor, acc: Int) {
                if (sensor.type == Sensor.TYPE_MAGNETIC_FIELD) {
                    accuracy = when (acc) {
                        SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> CompassAccuracy.HIGH
                        SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> CompassAccuracy.MEDIUM
                        SensorManager.SENSOR_STATUS_ACCURACY_LOW -> CompassAccuracy.LOW
                        else -> CompassAccuracy.UNRELIABLE
                    }
                }
            }
        }
        // The magnetometer is always registered: it supplies accuracy status and field strength.
        sm.registerListener(listener, magnet, SensorManager.SENSOR_DELAY_GAME)
        if (useFused) sm.registerListener(listener, rotation, SensorManager.SENSOR_DELAY_GAME)
        else sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_GAME)
        awaitClose { sm.unregisterListener(listener) }
    }

    private fun lowPass(input: FloatArray, out: FloatArray, a: Float) {
        for (i in 0..2) out[i] = out[i] + a * (input[i] - out[i])
    }
}

package app.meridian.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Barometric pressure in hPa, smoothed. Emits nothing on devices without a barometer. */
class BarometerSource(context: Context) {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = sm.getDefaultSensor(Sensor.TYPE_PRESSURE)

    val available: Boolean get() = sensor != null

    fun pressure(): Flow<Float> = callbackFlow {
        val s = sensor ?: run { close(); return@callbackFlow }
        var smoothed = 0f
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val p = e.values[0]
                smoothed = if (smoothed == 0f) p else smoothed + 0.1f * (p - smoothed)
                trySend(smoothed)
            }
            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
        }
        sm.registerListener(l, s, SensorManager.SENSOR_DELAY_NORMAL)
        awaitClose { sm.unregisterListener(l) }
    }

    companion object {
        /** Standard-atmosphere altitude for [pressure] given the sea-level reference [qnh] (hPa). */
        fun altitude(pressure: Float, qnh: Float): Double = SensorManager.getAltitude(qnh, pressure).toDouble()

        /** The sea-level pressure that makes [pressure] correspond to [knownAltitude]. */
        fun qnhFor(pressure: Float, knownAltitude: Double): Float =
            (pressure / Math.pow(1 - knownAltitude / 44330.0, 5.255)).toFloat()
    }
}

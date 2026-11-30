package app.meridian.core.format

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class DistanceUnit { KILOMETRES, MILES }
enum class AltitudeUnit { METRES, FEET }

/** A formatted value split into number and unit so the UI can style them separately. */
data class Quantity(val value: String, val unit: String) {
    override fun toString() = "$value $unit"
}

/**
 * Formatting that never shows more precision than the measurement carries: distances are rounded
 * relative to their size, altitudes to whole units, and accuracies are rounded up.
 */
object Units {
    private const val M_PER_MI = 1609.344
    private const val M_PER_FT = 0.3048

    private fun f(pattern: String, v: Double) = String.format(Locale.US, pattern, v)

    fun distance(metres: Double, unit: DistanceUnit): Quantity = when (unit) {
        DistanceUnit.KILOMETRES -> when {
            metres < 1000 -> Quantity(metres.roundToInt().toString(), "m")
            metres < 10_000 -> Quantity(f("%.2f", metres / 1000), "km")
            metres < 100_000 -> Quantity(f("%.1f", metres / 1000), "km")
            else -> Quantity((metres / 1000).roundToLong().toString(), "km")
        }
        DistanceUnit.MILES -> {
            val mi = metres / M_PER_MI
            when {
                mi < 0.1 -> Quantity((metres / M_PER_FT).roundToInt().toString(), "ft")
                mi < 10 -> Quantity(f("%.2f", mi), "mi")
                mi < 100 -> Quantity(f("%.1f", mi), "mi")
                else -> Quantity(mi.roundToLong().toString(), "mi")
            }
        }
    }

    fun altitude(metres: Double, unit: AltitudeUnit): Quantity = when (unit) {
        AltitudeUnit.METRES -> Quantity(metres.roundToInt().toString(), "m")
        AltitudeUnit.FEET -> Quantity((metres / M_PER_FT).roundToInt().toString(), "ft")
    }

    /** Accuracy is rounded up so the stated error is never smaller than the real one. */
    fun accuracy(metres: Float, unit: AltitudeUnit): String {
        val v = if (unit == AltitudeUnit.FEET) metres / M_PER_FT else metres.toDouble()
        val sym = if (unit == AltitudeUnit.FEET) "ft" else "m"
        return "±${kotlin.math.ceil(v).toInt()} $sym"
    }

    fun speed(mps: Float, unit: DistanceUnit): Quantity = when (unit) {
        DistanceUnit.KILOMETRES -> Quantity(f("%.1f", mps * 3.6), "km/h")
        DistanceUnit.MILES -> Quantity(f("%.1f", mps * 2.2369363), "mph")
    }

    fun duration(ms: Long): String {
        val totalMin = (ms / 60_000.0).roundToLong()
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h >= 24 -> "${h / 24}d ${h % 24}h"
            h > 0 -> "${h}h ${m.toString().padStart(2, '0')}m"
            else -> "${m}m"
        }
    }

    fun clock(ms: Long): String {
        val s = ms / 1000
        return String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
    }

    fun degrees(deg: Double): String = "${deg.roundToInt().mod(360).toString().padStart(3, '0')}°"

    fun coordinate(v: Double): String = f("%.5f", v)

    fun signedDegrees(deg: Double): String = (if (deg >= 0) "+" else "−") + f("%.1f", abs(deg)) + "°"
}

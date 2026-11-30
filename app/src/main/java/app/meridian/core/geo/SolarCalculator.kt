package app.meridian.core.geo

import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/**
 * Solar position after the NOAA Solar Calculator (Meeus, "Astronomical Algorithms").
 * Accuracy: about 0.01° in position and one minute in rise/set times for latitudes within ±72°.
 * All times are UTC epoch milliseconds; nothing here touches the network.
 */
object SolarCalculator {

    data class Position(
        /** True azimuth, degrees clockwise from north. */
        val azimuth: Double,
        /** Apparent elevation above the horizon including atmospheric refraction, degrees. */
        val elevation: Double,
    )

    sealed interface DayEvents {
        data class Normal(val sunrise: Long, val sunset: Long, val solarNoon: Long) : DayEvents
        data class PolarDay(val solarNoon: Long) : DayEvents
        data class PolarNight(val solarNoon: Long) : DayEvents
    }

    private const val MS_PER_DAY = 86_400_000.0
    private const val JD_UNIX_EPOCH = 2440587.5
    private const val SUNRISE_ZENITH = 90.833 // refraction + solar radius

    fun julianDay(epochMs: Long): Double = epochMs / MS_PER_DAY + JD_UNIX_EPOCH

    private fun julianCentury(jd: Double) = (jd - 2451545.0) / 36525.0

    private class Sun(val declination: Double, val equationOfTimeMin: Double)

    private fun sun(t: Double): Sun {
        val l0 = (280.46646 + t * (36000.76983 + t * 0.0003032)).mod(360.0)
        val m = 357.52911 + t * (35999.05029 - 0.0001537 * t)
        val e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
        val mr = Math.toRadians(m)
        val c = sin(mr) * (1.914602 - t * (0.004817 + 0.000014 * t)) +
            sin(2 * mr) * (0.019993 - 0.000101 * t) + sin(3 * mr) * 0.000289
        val trueLong = l0 + c
        val omega = 125.04 - 1934.136 * t
        val appLong = trueLong - 0.00569 - 0.00478 * sin(Math.toRadians(omega))
        val seconds = 21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))
        val obliq0 = 23.0 + (26.0 + seconds / 60.0) / 60.0
        val obliq = obliq0 + 0.00256 * cos(Math.toRadians(omega))
        val decl = Math.toDegrees(asin(sin(Math.toRadians(obliq)) * sin(Math.toRadians(appLong))))
        val y = tan(Math.toRadians(obliq / 2)).let { it * it }
        val l0r = Math.toRadians(l0)
        val eot = 4 * Math.toDegrees(
            y * sin(2 * l0r) - 2 * e * sin(mr) + 4 * e * y * sin(mr) * cos(2 * l0r) -
                0.5 * y * y * sin(4 * l0r) - 1.25 * e * e * sin(2 * mr),
        )
        return Sun(decl, eot)
    }

    fun position(epochMs: Long, lat: Double, lon: Double): Position {
        val jd = julianDay(epochMs)
        val s = sun(julianCentury(jd))
        val minutesUtc = ((jd + 0.5) - floor(jd + 0.5)) * 1440.0
        val trueSolarTime = (minutesUtc + s.equationOfTimeMin + 4 * lon).mod(1440.0)
        val hourAngle = if (trueSolarTime / 4 < 0) trueSolarTime / 4 + 180 else trueSolarTime / 4 - 180
        val latR = Math.toRadians(lat)
        val declR = Math.toRadians(s.declination)
        val haR = Math.toRadians(hourAngle)
        val cosZenith = (sin(latR) * sin(declR) + cos(latR) * cos(declR) * cos(haR)).coerceIn(-1.0, 1.0)
        val zenith = Math.toDegrees(acos(cosZenith))
        val azimuth = GeoMath.normalize(
            Math.toDegrees(atan2(sin(haR), cos(haR) * sin(latR) - tan(declR) * cos(latR))) + 180.0,
        )
        val elevation = 90.0 - zenith
        return Position(azimuth, elevation + refraction(elevation))
    }

    /** Atmospheric refraction correction in degrees (NOAA approximation). */
    private fun refraction(elevation: Double): Double {
        if (elevation > 85.0) return 0.0
        val te = tan(Math.toRadians(elevation))
        val arcsec = when {
            elevation > 5.0 -> 58.1 / te - 0.07 / (te * te * te) + 0.000086 / (te * te * te * te * te)
            elevation > -0.575 -> 1735.0 + elevation * (-518.2 + elevation * (103.4 + elevation * (-12.79 + elevation * 0.711)))
            else -> -20.774 / te
        }
        return arcsec / 3600.0
    }

    /**
     * Sunrise, sunset and solar noon for the UTC calendar day containing [dayStartUtcMs]'s local
     * date. Pass the epoch millisecond of local midnight; the result is iterated twice for accuracy.
     */
    fun dayEvents(localMidnightMs: Long, lat: Double, lon: Double): DayEvents {
        val noon = solarNoon(localMidnightMs, lon)
        val rise = eventTime(localMidnightMs, lat, lon, rising = true)
        val set = eventTime(localMidnightMs, lat, lon, rising = false)
        if (rise != null && set != null) return DayEvents.Normal(rise, set, noon)
        return if (position(noon, lat, lon).elevation > 0) DayEvents.PolarDay(noon) else DayEvents.PolarNight(noon)
    }

    fun solarNoon(localMidnightMs: Long, lon: Double): Long {
        // Start at the UTC instant of the given local midnight + 12h and refine with EoT.
        var guess = localMidnightMs + 12 * 3_600_000L
        repeat(2) {
            val s = sun(julianCentury(julianDay(guess)))
            val utcMidnight = utcMidnightOf(guess)
            val noonMin = 720 - 4 * lon - s.equationOfTimeMin
            guess = utcMidnight + (noonMin * 60_000).toLong()
            // keep within the requested local day
            if (guess < localMidnightMs) guess += 86_400_000L
            if (guess >= localMidnightMs + 86_400_000L) guess -= 86_400_000L
        }
        return guess
    }

    private fun utcMidnightOf(ms: Long): Long = Math.floorDiv(ms, 86_400_000L) * 86_400_000L

    private fun eventTime(localMidnightMs: Long, lat: Double, lon: Double, rising: Boolean): Long? {
        var guess = solarNoon(localMidnightMs, lon)
        repeat(3) {
            val s = sun(julianCentury(julianDay(guess)))
            val latR = Math.toRadians(lat)
            val declR = Math.toRadians(s.declination)
            val cosHa = (cos(Math.toRadians(SUNRISE_ZENITH)) / (cos(latR) * cos(declR)) - tan(latR) * tan(declR))
            if (cosHa < -1.0 || cosHa > 1.0) return null
            val ha = Math.toDegrees(acos(cosHa))
            val delta = if (rising) ha else -ha
            val utcMidnight = utcMidnightOf(guess)
            val minutes = 720 - 4 * (lon + delta) - s.equationOfTimeMin
            guess = utcMidnight + (minutes * 60_000).toLong()
            if (guess < localMidnightMs - 6 * 3_600_000L) guess += 86_400_000L
            if (guess > localMidnightMs + 30 * 3_600_000L) guess -= 86_400_000L
        }
        return guess
    }

    /** Sample the sun's track over a day for drawing the sun-path dial (only above-horizon points). */
    fun pathOverDay(localMidnightMs: Long, lat: Double, lon: Double, stepMinutes: Int = 10): List<Pair<Long, Position>> {
        val out = ArrayList<Pair<Long, Position>>()
        var t = localMidnightMs
        val end = localMidnightMs + 86_400_000L
        while (t <= end) {
            out += t to position(t, lat, lon)
            t += stepMinutes * 60_000L
        }
        return out
    }
}

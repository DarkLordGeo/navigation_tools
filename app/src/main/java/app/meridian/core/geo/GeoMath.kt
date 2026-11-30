package app.meridian.core.geo

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

data class LatLon(val lat: Double, val lon: Double) {
    init {
        require(lat in -90.0..90.0) { "latitude out of range: $lat" }
        require(lon in -180.0..180.0) { "longitude out of range: $lon" }
    }
}

/** Geodesic calculations on the WGS84 ellipsoid. Distances in metres, angles in degrees. */
object GeoMath {
    private const val A = 6378137.0
    private const val F = 1 / 298.257223563
    private const val B = A * (1 - F)
    const val EARTH_MEAN_RADIUS = 6371008.8

    /** Great-circle distance on a sphere; error below 0.5 %, used for cheap cumulative sums. */
    fun haversine(a: LatLon, b: LatLon): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2).let { it * it } +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_MEAN_RADIUS * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    data class Inverse(val distance: Double, val initialBearing: Double, val finalBearing: Double)

    /**
     * Vincenty's inverse formula on WGS84 (millimetre accuracy). Falls back to the spherical
     * solution for the rare nearly-antipodal pairs where the iteration does not converge.
     */
    fun inverse(p1: LatLon, p2: LatLon): Inverse {
        if (p1.lat == p2.lat && p1.lon == p2.lon) return Inverse(0.0, 0.0, 0.0)
        val l = Math.toRadians(p2.lon - p1.lon)
        val u1 = atan((1 - F) * tan(Math.toRadians(p1.lat)))
        val u2 = atan((1 - F) * tan(Math.toRadians(p2.lat)))
        val sinU1 = sin(u1); val cosU1 = cos(u1)
        val sinU2 = sin(u2); val cosU2 = cos(u2)
        var lambda = l
        var iter = 0
        var sinSigma: Double; var cosSigma: Double; var sigma: Double
        var cosSqAlpha: Double; var cos2SigmaM: Double
        var sinLambda: Double; var cosLambda: Double
        do {
            sinLambda = sin(lambda); cosLambda = cos(lambda)
            val t1 = cosU2 * sinLambda
            val t2 = cosU1 * sinU2 - sinU1 * cosU2 * cosLambda
            sinSigma = sqrt(t1 * t1 + t2 * t2)
            if (sinSigma == 0.0) return Inverse(0.0, 0.0, 0.0)
            cosSigma = sinU1 * sinU2 + cosU1 * cosU2 * cosLambda
            sigma = atan2(sinSigma, cosSigma)
            val sinAlpha = cosU1 * cosU2 * sinLambda / sinSigma
            cosSqAlpha = 1 - sinAlpha * sinAlpha
            cos2SigmaM = if (cosSqAlpha != 0.0) cosSigma - 2 * sinU1 * sinU2 / cosSqAlpha else 0.0
            val c = F / 16 * cosSqAlpha * (4 + F * (4 - 3 * cosSqAlpha))
            val prev = lambda
            lambda = l + (1 - c) * F * sinAlpha *
                (sigma + c * sinSigma * (cos2SigmaM + c * cosSigma * (-1 + 2 * cos2SigmaM * cos2SigmaM)))
            if (abs(lambda - prev) < 1e-12) break
        } while (++iter < 200)
        if (iter >= 200) {
            return Inverse(haversine(p1, p2), initialBearing(p1, p2), initialBearing(p2, p1).let { normalize(it + 180) })
        }
        val uSq = cosSqAlpha * (A * A - B * B) / (B * B)
        val bigA = 1 + uSq / 16384 * (4096 + uSq * (-768 + uSq * (320 - 175 * uSq)))
        val bigB = uSq / 1024 * (256 + uSq * (-128 + uSq * (74 - 47 * uSq)))
        val deltaSigma = bigB * sinSigma * (cos2SigmaM + bigB / 4 * (cosSigma * (-1 + 2 * cos2SigmaM * cos2SigmaM) -
            bigB / 6 * cos2SigmaM * (-3 + 4 * sinSigma * sinSigma) * (-3 + 4 * cos2SigmaM * cos2SigmaM)))
        val s = B * bigA * (sigma - deltaSigma)
        val fwd = atan2(cosU2 * sinLambda, cosU1 * sinU2 - sinU1 * cosU2 * cosLambda)
        val rev = atan2(cosU1 * sinLambda, -sinU1 * cosU2 + cosU1 * sinU2 * cosLambda)
        return Inverse(s, normalize(Math.toDegrees(fwd)), normalize(Math.toDegrees(rev)))
    }

    fun distance(a: LatLon, b: LatLon): Double = inverse(a, b).distance

    /** True bearing from [a] to [b] along the ellipsoidal geodesic, 0..360. */
    fun bearing(a: LatLon, b: LatLon): Double = inverse(a, b).initialBearing

    /** Spherical initial bearing; used only as a fallback. */
    fun initialBearing(a: LatLon, b: LatLon): Double {
        val p1 = Math.toRadians(a.lat); val p2 = Math.toRadians(b.lat)
        val dl = Math.toRadians(b.lon - a.lon)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return normalize(Math.toDegrees(atan2(y, x)))
    }

    /** Spherical destination point, used for drawing short guide lines on the map. */
    fun destination(start: LatLon, bearingDeg: Double, distanceM: Double): LatLon {
        val d = distanceM / EARTH_MEAN_RADIUS
        val br = Math.toRadians(bearingDeg)
        val p1 = Math.toRadians(start.lat); val l1 = Math.toRadians(start.lon)
        val p2 = asin(sin(p1) * cos(d) + cos(p1) * sin(d) * cos(br))
        val l2 = l1 + atan2(sin(br) * sin(d) * cos(p1), cos(d) - sin(p1) * sin(p2))
        return LatLon(Math.toDegrees(p2), wrapLon(Math.toDegrees(l2)))
    }

    /** Length of a polyline using the ellipsoidal distance between consecutive points. */
    fun pathLength(points: List<LatLon>): Double {
        var sum = 0.0
        for (i in 1 until points.size) sum += distance(points[i - 1], points[i])
        return sum
    }

    fun normalize(deg: Double): Double {
        val r = deg % 360.0
        return if (r < 0) r + 360.0 else r
    }

    /** Smallest signed angle from [from] to [to], in -180..180. */
    fun angleDelta(from: Double, to: Double): Double {
        var d = normalize(to) - normalize(from)
        if (d > 180) d -= 360
        if (d < -180) d += 360
        return d
    }

    fun wrapLon(lon: Double): Double {
        var l = (lon + 180) % 360
        if (l < 0) l += 360
        return l - 180
    }

    private val CARDINALS16 = arrayOf(
        "N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE",
        "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW",
    )

    fun cardinal(deg: Double): String = CARDINALS16[(floor(normalize(deg) / 22.5 + 0.5).toInt()) % 16]

    /** Degrees, minutes, seconds, e.g. 41°41'36.2"N. */
    fun toDms(value: Double, isLat: Boolean): String {
        val hemi = if (isLat) (if (value >= 0) "N" else "S") else (if (value >= 0) "E" else "W")
        val v = abs(value)
        var d = floor(v).toInt()
        var m = floor((v - d) * 60).toInt()
        var s = ((v - d) * 60 - m) * 60
        if (s >= 59.95) { s = 0.0; m += 1 }
        if (m >= 60) { m = 0; d += 1 }
        return String.format(java.util.Locale.US, "%d°%02d'%04.1f\"%s", d, m, s, hemi)
    }
}

package app.meridian.core.geo

import kotlin.math.max

/** One position sample as the trackers see it. Altitude is metres above mean sea level. */
data class TrackSample(
    val time: Long,
    val lat: Double,
    val lon: Double,
    val horizontalAccuracy: Float?,
    val altitudeMsl: Double?,
    val verticalAccuracy: Float?,
)

/**
 * Accumulates distance travelled while rejecting GPS jitter.
 *
 * A standing phone wanders several metres between fixes; summing those steps inflates distance
 * badly. A sample is only counted once it is further from the last accepted point than both
 * accuracy radii together (bounded to 5..40 m), so two fixes whose error circles overlap never
 * count as movement. Fixes worse than [maxAccuracy] are ignored.
 */
class DistanceAccumulator(private val maxAccuracy: Float = 35f) {
    var distance = 0.0
        private set
    private var anchor: TrackSample? = null

    /** Returns true if the sample was accepted as a new track vertex. */
    fun add(s: TrackSample): Boolean {
        val acc = s.horizontalAccuracy ?: maxAccuracy
        if (acc > maxAccuracy) return false
        val a = anchor
        if (a == null) {
            anchor = s
            return true
        }
        val d = GeoMath.distance(LatLon(a.lat, a.lon), LatLon(s.lat, s.lon))
        val threshold = ((a.horizontalAccuracy ?: acc) + acc).toDouble().coerceIn(5.0, 40.0)
        if (d < threshold) return false
        distance += d
        anchor = s
        return true
    }

    fun reset() {
        distance = 0.0
        anchor = null
    }
}

/**
 * Elevation gain and loss with hysteresis. Altitude noise (±10 m for GPS, ±1 m for a barometer)
 * would otherwise be counted as climbing; a change is only committed once the altitude has moved
 * [threshold] metres away from the last committed level.
 */
class ElevationAccumulator(private val threshold: Double) {
    var gain = 0.0
        private set
    var loss = 0.0
        private set
    var min: Double? = null
        private set
    var max: Double? = null
        private set
    private var level: Double? = null

    fun add(altitude: Double) {
        min = min?.let { kotlin.math.min(it, altitude) } ?: altitude
        max = max?.let { max(it, altitude) } ?: altitude
        val l = level
        if (l == null) {
            level = altitude
            return
        }
        val d = altitude - l
        if (d >= threshold) {
            gain += d; level = altitude
        } else if (d <= -threshold) {
            loss += -d; level = altitude
        }
    }

    fun reset() {
        gain = 0.0; loss = 0.0; min = null; max = null; level = null
    }

    companion object {
        const val GPS_THRESHOLD = 10.0
        const val BAROMETER_THRESHOLD = 2.0
    }
}

data class TrackSummary(
    val distance: Double,
    val gain: Double,
    val loss: Double,
    val minAltitude: Double?,
    val maxAltitude: Double?,
    val durationMs: Long,
)

object TrackSummaries {
    /** Recomputes a summary from stored samples (used for saved journeys and imports). */
    fun summarize(samples: List<TrackSample>, movingDurationMs: Long? = null): TrackSummary {
        val d = DistanceAccumulator()
        val e = ElevationAccumulator(ElevationAccumulator.GPS_THRESHOLD)
        samples.forEach { s ->
            d.add(s)
            s.altitudeMsl?.let(e::add)
        }
        val duration = movingDurationMs ?: if (samples.size >= 2) samples.last().time - samples.first().time else 0L
        return TrackSummary(d.distance, e.gain, e.loss, e.min, e.max, duration)
    }
}

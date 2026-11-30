package app.meridian.core.geo

import app.meridian.core.format.AltitudeUnit
import app.meridian.core.format.DistanceUnit
import app.meridian.core.format.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import kotlin.random.Random

class TrackStatsTest {
    private val start = LatLon(41.6934, 44.8015)

    private fun sample(p: LatLon, t: Long, acc: Float = 5f, alt: Double? = null) =
        TrackSample(t, p.lat, p.lon, acc, alt, null)

    @Test
    fun stationaryJitterDoesNotAccumulate() {
        val d = DistanceAccumulator()
        val rnd = Random(1)
        repeat(600) { i ->
            val p = GeoMath.destination(start, rnd.nextDouble(0.0, 360.0), rnd.nextDouble(0.0, 4.0))
            d.add(sample(p, i * 1000L))
        }
        assertEquals(0.0, d.distance, 0.0)
    }

    @Test
    fun straightWalkIsMeasuredAccurately() {
        val d = DistanceAccumulator()
        for (i in 0..200) d.add(sample(GeoMath.destination(start, 30.0, i * 5.0), i * 1000L))
        assertEquals(1000.0, d.distance, 15.0)
    }

    @Test
    fun poorFixesAreRejected() {
        val d = DistanceAccumulator()
        assertFalse(d.add(sample(start, 0, acc = 80f)))
        assertEquals(0.0, d.distance, 0.0)
    }

    @Test
    fun elevationHysteresisIgnoresNoise() {
        val e = ElevationAccumulator(ElevationAccumulator.GPS_THRESHOLD)
        val rnd = Random(7)
        repeat(500) { e.add(500 + rnd.nextDouble(-4.0, 4.0)) }
        assertEquals(0.0, e.gain, 0.0)
        assertEquals(0.0, e.loss, 0.0)
    }

    @Test
    fun climbAndDescentAreCounted() {
        val e = ElevationAccumulator(ElevationAccumulator.GPS_THRESHOLD)
        for (h in 500..800) e.add(h.toDouble())
        for (h in 800 downTo 650) e.add(h.toDouble())
        assertEquals(300.0, e.gain, 10.0)
        assertEquals(150.0, e.loss, 10.0)
        assertEquals(500.0, e.min!!, 0.0)
        assertEquals(800.0, e.max!!, 0.0)
    }

    @Test
    fun unitsNeverOverstatePrecision() {
        assertEquals("850 m", Units.distance(850.4, DistanceUnit.KILOMETRES).toString())
        assertEquals("1.25 km", Units.distance(1249.6, DistanceUnit.KILOMETRES).toString())
        assertEquals("99.6 km", Units.distance(99_640.0, DistanceUnit.KILOMETRES).toString())
        assertEquals("62.0 mi", Units.distance(99_800.0, DistanceUnit.MILES).toString())
        assertEquals("1467 ft", Units.altitude(447.2, AltitudeUnit.FEET).toString())
        assertEquals("±4 m", Units.accuracy(3.2f, AltitudeUnit.METRES))
        assertEquals("007°", Units.degrees(6.6))
        assertEquals("000°", Units.degrees(359.7))
        assertEquals("1h 05m", Units.duration(65 * 60_000L))
    }
}

package app.meridian.core.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TrackStatsTest {
    private fun sample(t: Long, lat: Double, lon: Double, acc: Float = 5f, alt: Double? = null) =
        TrackSample(t, lat, lon, acc, alt, null)

    @Test
    fun stationaryJitterDoesNotAccumulateDistance() {
        val rnd = Random(7)
        val acc = DistanceAccumulator()
        repeat(600) { i ->
            // ±4 m of noise around a fixed point with 5 m reported accuracy
            val dLat = (rnd.nextDouble() - 0.5) * 8 / 111_000
            val dLon = (rnd.nextDouble() - 0.5) * 8 / 83_000
            acc.add(sample(i * 1000L, 41.9 + dLat, 45.97 + dLon))
        }
        assertEquals(0.0, acc.distance, 0.0)
    }

    @Test
    fun straightWalkIsMeasuredAccurately() {
        val acc = DistanceAccumulator()
        // 1 km due north in 10 m steps
        for (i in 0..100) acc.add(sample(i * 7000L, 41.9 + i * 10.0 / 111_090, 45.97))
        val truth = GeoMath.distance(LatLon(41.9, 45.97), LatLon(41.9 + 1000.0 / 111_090, 45.97))
        assertEquals(truth, acc.distance, truth * 0.01)
    }

    @Test
    fun poorFixesAreRejected() {
        val acc = DistanceAccumulator(maxAccuracy = 35f)
        assertTrue(acc.add(sample(0, 41.0, 44.0)))
        assertFalse(acc.add(sample(1000, 41.01, 44.0, acc = 120f)))
        assertEquals(0.0, acc.distance, 0.0)
    }

    @Test
    fun elevationHysteresisIgnoresNoise() {
        val e = ElevationAccumulator(ElevationAccumulator.GPS_THRESHOLD)
        val rnd = Random(3)
        repeat(500) { e.add(500 + (rnd.nextDouble() - 0.5) * 12) } // ±6 m noise, flat ground
        assertEquals(0.0, e.gain, 0.0)
        assertEquals(0.0, e.loss, 0.0)
    }

    @Test
    fun elevationGainAndLossOnAHill() {
        val e = ElevationAccumulator(ElevationAccumulator.GPS_THRESHOLD)
        (0..300).forEach { e.add(400.0 + it) }       // climb 300 m
        (300 downTo 100).forEach { e.add(400.0 + it) } // descend 200 m
        assertEquals(300.0, e.gain, 10.0)
        assertEquals(200.0, e.loss, 10.0)
        assertEquals(400.0, e.min!!, 0.0)
        assertEquals(700.0, e.max!!, 0.0)
    }

    @Test
    fun summaryFromSamples() {
        val pts = (0..50).map { sample(it * 10_000L, 41.9 + it * 20.0 / 111_090, 45.97, alt = 450.0 + it * 2) }
        val s = TrackSummaries.summarize(pts)
        assertEquals(1000.0, s.distance, 15.0)
        assertEquals(100.0, s.gain, 10.0)
        assertEquals(500_000L, s.durationMs)
    }
}

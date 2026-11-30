package app.meridian.core.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Reference values were generated with PyEphem 4.x (an independent implementation of the VSOP87
 * solar theory), see README "Verification". NOAA's algorithm is expected to agree to ~0.05° in
 * position and ~1 minute in rise/set. Rise/set references use the sun's
 * centre at -50' (NOAA convention: refraction 34' + solar radius 16').
 */
class SolarCalculatorTest {
    private val tbilisi = 41.6934 to 44.8015
    private val village = 41.90645 to 45.97809

    private fun assertAngle(expected: Double, actual: Double, tol: Double) =
        assertTrue("expected $expected got $actual", abs(GeoMath.angleDelta(expected, actual)) <= tol)

    @Test
    fun positionMatchesEphem() {
        data class C(val ms: Long, val lat: Double, val lon: Double, val az: Double, val el: Double)
        listOf(
            C(1782028800000, tbilisi.first, tbilisi.second, 139.595, 67.567),   // 2026-06-21 08:00Z
            C(1797852600000, tbilisi.first, tbilisi.second, 215.807, 16.127),   // 2026-12-21 11:30Z
            C(1796033700000, village.first, village.second, 202.816, 23.111),   // 2026-11-30 10:15Z
            C(1773972000000, -33.8688, 151.2093, 1.228, 56.345),                // Sydney equinox noon
        ).forEach { c ->
            val p = SolarCalculator.position(c.ms, c.lat, c.lon)
            assertAngle(c.az, p.azimuth, 0.15)
            assertEquals(c.el, p.elevation, 0.1)
        }
    }

    @Test
    fun riseSetMatchesEphem() {
        data class C(val midnight: Long, val lat: Double, val lon: Double, val rise: Long, val set: Long, val noon: Long)
        listOf(
            C(1781985600000, tbilisi.first, tbilisi.second, 1782005181000, 1782059928000, 1782032555000),
            C(1797796800000, tbilisi.first, tbilisi.second, 1797827059000, 1797859995000, 1797843527000),
            C(1795982400000, village.first, village.second, 1796011373000, 1796045171000, 1796028280000),
        ).forEach { c ->
            val ev = SolarCalculator.dayEvents(c.midnight, c.lat, c.lon) as SolarCalculator.DayEvents.Normal
            assertEquals("sunrise", c.rise.toDouble(), ev.sunrise.toDouble(), 60_000.0)
            assertEquals("sunset", c.set.toDouble(), ev.sunset.toDouble(), 60_000.0)
            assertEquals("noon", c.noon.toDouble(), ev.solarNoon.toDouble(), 60_000.0)
        }
    }

    @Test
    fun polarDayAndNight() {
        // Longyearbyen, 78.2N: midnight sun on 21 June, polar night on 21 December (UTC+2 midnights).
        val june = SolarCalculator.dayEvents(1781992800000, 78.22, 15.65)
        val december = SolarCalculator.dayEvents(1797804000000, 78.22, 15.65)
        assertTrue(june is SolarCalculator.DayEvents.PolarDay)
        assertTrue(december is SolarCalculator.DayEvents.PolarNight)
    }

    @Test
    fun noonSunIsDueSouthInGeorgia() {
        val midnight = 1795982400000
        val ev = SolarCalculator.dayEvents(midnight, village.first, village.second) as SolarCalculator.DayEvents.Normal
        val p = SolarCalculator.position(ev.solarNoon, village.first, village.second)
        assertAngle(180.0, p.azimuth, 0.5)
    }
}

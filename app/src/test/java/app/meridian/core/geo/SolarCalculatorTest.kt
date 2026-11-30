package app.meridian.core.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reference values computed independently with PyEphem 4.2 (see docs/VERIFICATION.md). */
class SolarCalculatorTest {
    private fun assertPos(ms: Long, lat: Double, lon: Double, az: Double, el: Double) {
        val p = SolarCalculator.position(ms, lat, lon)
        assertEquals("azimuth", az, p.azimuth, 0.15)
        assertEquals("elevation", el, p.elevation, 0.15)
    }

    @Test
    fun positionMatchesEphemeris() {
        assertPos(1782028800000, 41.6934, 44.8015, 139.595, 67.567)   // Tbilisi, 2026-06-21 08:00 UTC
        assertPos(1797852600000, 41.6934, 44.8015, 215.807, 16.127)   // Tbilisi, 2026-12-21 11:30 UTC
        assertPos(1796033700000, 41.90645, 45.97809, 202.816, 23.111) // Akhalsopeli, 2026-11-30
        assertPos(1773972000000, -33.8688, 151.2093, 1.228, 56.345)   // Sydney, southern hemisphere
    }

    private fun assertDay(midnight: Long, lat: Double, lon: Double, rise: Long, set: Long, noon: Long) {
        val e = SolarCalculator.dayEvents(midnight, lat, lon)
        assertTrue(e is SolarCalculator.DayEvents.Normal)
        e as SolarCalculator.DayEvents.Normal
        val tol = 60_000L // one minute (references use PyEphem with the sun's centre at -50')
        assertEquals("sunrise", rise.toDouble(), e.sunrise.toDouble(), tol.toDouble())
        assertEquals("sunset", set.toDouble(), e.sunset.toDouble(), tol.toDouble())
        assertEquals("noon", noon.toDouble(), e.solarNoon.toDouble(), 30_000.0)
    }

    @Test
    fun riseSetMatchesEphemeris() {
        assertDay(1781985600000, 41.6934, 44.8015, 1782005183000, 1782059926000, 1782032555000)
        assertDay(1797796800000, 41.6934, 44.8015, 1797827057000, 1797859997000, 1797843527000)
        assertDay(1795982400000, 41.90645, 45.97809, 1796011371000, 1796045172000, 1796028280000)
    }

    @Test
    fun polarDayAndNight() {
        // Longyearbyen (78.2 N): midnight sun in June, polar night in December.
        val june = 1781985600000L + 4 * 3_600_000L - 3_600_000L * 2
        val dec = 1797796800000L + 2 * 3_600_000L
        assertTrue(SolarCalculator.dayEvents(june, 78.22, 15.65) is SolarCalculator.DayEvents.PolarDay)
        assertTrue(SolarCalculator.dayEvents(dec, 78.22, 15.65) is SolarCalculator.DayEvents.PolarNight)
    }
}

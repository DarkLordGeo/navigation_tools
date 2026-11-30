package app.meridian.core.format

import org.junit.Assert.assertEquals
import org.junit.Test

class UnitsTest {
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

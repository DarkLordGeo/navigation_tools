package app.meridian.core.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoMathTest {
    private val tbilisi = LatLon(41.6934, 44.8015)
    private val akhalsopeli = LatLon(41.90645, 45.97809)

    @Test
    fun vincentyMatchesGeoscienceAustraliaReference() {
        // Flinders Peak -> Buninyong, the standard Vincenty test case: 54 972.271 m, az 306°52'05.37".
        val flinders = LatLon(-(37 + 57 / 60.0 + 3.72030 / 3600), 144 + 25 / 60.0 + 29.52440 / 3600)
        val buninyong = LatLon(-(37 + 39 / 60.0 + 10.15610 / 3600), 143 + 55 / 60.0 + 35.38390 / 3600)
        val r = GeoMath.inverse(flinders, buninyong)
        assertEquals(54972.271, r.distance, 0.002)
        assertEquals(306 + 52 / 60.0 + 5.37 / 3600, r.initialBearing, 1e-5)
    }

    @Test
    fun haversineWithinHalfPercentOfVincenty() {
        val v = GeoMath.distance(tbilisi, akhalsopeli)
        val h = GeoMath.haversine(tbilisi, akhalsopeli)
        assertTrue("distance $v", v in 99_000.0..101_000.0)
        assertEquals(0.0, (h - v) / v, 0.005)
    }

    @Test
    fun bearingTbilisiToAkhalsopeliIsEastNorthEast() {
        val b = GeoMath.bearing(tbilisi, akhalsopeli)
        assertEquals(76.0, b, 1.0)
        assertEquals("ENE", GeoMath.cardinal(b))
    }

    @Test
    fun cardinalPointsAndWrapping() {
        assertEquals("N", GeoMath.cardinal(0.0))
        assertEquals("N", GeoMath.cardinal(359.0))
        assertEquals("E", GeoMath.cardinal(90.0))
        assertEquals("SSW", GeoMath.cardinal(202.5))
        assertEquals("NW", GeoMath.cardinal(-45.0))
        assertEquals(10.0, GeoMath.angleDelta(355.0, 5.0), 1e-9)
        assertEquals(-10.0, GeoMath.angleDelta(5.0, 355.0), 1e-9)
        assertEquals(180.0, GeoMath.normalize(-180.0), 1e-9)
    }

    @Test
    fun destinationRoundTrips() {
        val p = GeoMath.destination(tbilisi, 45.0, 10_000.0)
        assertEquals(10_000.0, GeoMath.haversine(tbilisi, p), 1.0)
        assertEquals(45.0, GeoMath.initialBearing(tbilisi, p), 0.01)
    }

    @Test
    fun zeroDistanceAndPathLength() {
        assertEquals(0.0, GeoMath.distance(tbilisi, tbilisi), 0.0)
        val path = listOf(tbilisi, GeoMath.destination(tbilisi, 0.0, 1000.0), GeoMath.destination(tbilisi, 0.0, 2000.0))
        // points are placed on a sphere and measured on the ellipsoid: allow 0.3 %
        assertEquals(2000.0, GeoMath.pathLength(path), 6.0)
    }

    @Test
    fun dmsFormatting() {
        assertEquals("41°41'36.2\"N", GeoMath.toDms(41.6934, true))
        assertEquals("44°48'05.4\"E", GeoMath.toDms(44.8015, false))
        assertEquals("33°52'07.7\"S", GeoMath.toDms(-33.8688, true))
    }

    @Test
    fun coordinateParserFormats() {
        assertEquals(LatLon(41.7151, 44.8271), CoordinateParser.parse("41.7151, 44.8271"))
        assertEquals(LatLon(41.7151, 44.8271), CoordinateParser.parse("41.7151 44.8271"))
        val dms = CoordinateParser.parse("41°41'36.2\"N 44°48'05.4\"E")
        assertNotNull(dms)
        assertEquals(41.6934, dms!!.lat, 1e-4)
        assertEquals(44.8015, dms.lon, 1e-4)
        val south = CoordinateParser.parse("33°52'07.7\"S 151°12'33.5\"E")!!
        assertEquals(-33.8688, south.lat, 1e-4)
        assertNull(CoordinateParser.parse("hello"))
        assertNull(CoordinateParser.parse("95.0, 44.0"))
    }
}

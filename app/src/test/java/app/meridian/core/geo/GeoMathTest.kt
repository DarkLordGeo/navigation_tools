package app.meridian.core.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoMathTest {
    private fun dms(d: Int, m: Int, s: Double, neg: Boolean = false) = (d + m / 60.0 + s / 3600.0).let { if (neg) -it else it }

    @Test
    fun vincentyMatchesGeoscienceAustraliaReference() {
        // Flinders Peak -> Buninyong, the standard Vincenty test case (Geoscience Australia).
        val flinders = LatLon(dms(37, 57, 3.72030, neg = true), dms(144, 25, 29.52440))
        val buninyong = LatLon(dms(37, 39, 10.15610, neg = true), dms(143, 55, 35.38390))
        val inv = GeoMath.inverse(flinders, buninyong)
        assertEquals(54972.271, inv.distance, 0.001)
        assertEquals(dms(306, 52, 5.37), inv.initialBearing, 1e-5)
        // GA publishes the reverse azimuth (2 -> 1); finalBearing is the forward azimuth at point 2.
        assertEquals(dms(127, 10, 25.07) + 180.0, inv.finalBearing, 1e-5)
    }

    @Test
    fun tbilisiToAkhalsopeliIsAbout100kmEastNorthEast() {
        val tbilisi = LatLon(41.6934, 44.8015)
        val village = LatLon(41.90645, 45.97809)
        val d = GeoMath.distance(tbilisi, village)
        assertEquals(100_000.0, d, 2_000.0)
        // the spherical model agrees to within 0.5 %
        assertEquals(d, GeoMath.haversine(tbilisi, village), d * 0.005)
        val b = GeoMath.bearing(tbilisi, village)
        assertTrue("bearing $b", b in 70.0..80.0)
        assertEquals("ENE", GeoMath.cardinal(b))
    }

    @Test
    fun meridianDistanceOfOneDegree() {
        // One degree of latitude at 45° on WGS84 is 111,131.7 m.
        assertEquals(111_131.7, GeoMath.distance(LatLon(44.5, 10.0), LatLon(45.5, 10.0)), 1.0)
    }

    @Test
    fun zeroDistanceForIdenticalPoints() {
        val p = LatLon(42.0, 44.0)
        assertEquals(0.0, GeoMath.distance(p, p), 0.0)
    }

    @Test
    fun destinationRoundTrip() {
        val start = LatLon(41.7, 44.8)
        val end = GeoMath.destination(start, 123.0, 25_000.0)
        assertEquals(25_000.0, GeoMath.distance(start, end), 25_000.0 * 0.005)
        assertEquals(123.0, GeoMath.bearing(start, end), 0.3)
    }

    @Test
    fun angleHelpers() {
        assertEquals(20.0, GeoMath.angleDelta(350.0, 10.0), 1e-9)
        assertEquals(-20.0, GeoMath.angleDelta(10.0, 350.0), 1e-9)
        assertEquals(350.0, GeoMath.normalize(-10.0), 1e-9)
        assertEquals("N", GeoMath.cardinal(359.0))
        assertEquals("SW", GeoMath.cardinal(225.0))
        assertEquals(-179.0, GeoMath.wrapLon(181.0), 1e-9)
    }

    @Test
    fun dmsFormatting() {
        assertEquals("41°41'36.2\"N", GeoMath.toDms(41.69339, true))
        assertEquals("44°48'05.4\"E", GeoMath.toDms(44.8015, false))
        // seconds that round to 60.0 carry into the minutes
        assertEquals("1°00'00.0\"S", GeoMath.toDms(-0.999999, true))
    }

    @Test
    fun pathLengthSumsSegments() {
        val pts = listOf(LatLon(41.0, 44.0), LatLon(41.01, 44.0), LatLon(41.01, 44.01))
        val expected = GeoMath.distance(pts[0], pts[1]) + GeoMath.distance(pts[1], pts[2])
        assertEquals(expected, GeoMath.pathLength(pts), 1e-6)
    }

    @Test
    fun coordinateParser() {
        assertEquals(LatLon(41.90645, 45.97809), CoordinateParser.parse("41.90645, 45.97809"))
        assertEquals(LatLon(41.90645, 45.97809), CoordinateParser.parse("41.90645 45.97809"))
        val dms = CoordinateParser.parse("41°54'23.2\"N 45°58'41.1\"E")
        assertNotNull(dms)
        dms!!
        assertEquals(41.90644, dms.lat, 1e-4)
        assertEquals(45.97808, dms.lon, 1e-4)
        val west = CoordinateParser.parse("33°51'S 151°12'E")!!
        assertEquals(-33.85, west.lat, 1e-6)
        assertNull(CoordinateParser.parse("95.0, 10.0"))
        assertNull(CoordinateParser.parse("hello"))
    }
}

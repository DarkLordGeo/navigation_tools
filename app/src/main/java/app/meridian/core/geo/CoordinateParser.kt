package app.meridian.core.geo

/**
 * Parses coordinates typed by a person: "41.7151, 44.8271", "41.7151 44.8271",
 * "41°42'54.4\"N 44°49'37.6\"E", "N41 42.906 E44 49.626". Returns null when unsure.
 */
object CoordinateParser {
    private val DECIMAL_PAIR = Regex("""^\s*([+-]?\d{1,2}(?:\.\d+)?)\s*[,;\s]\s*([+-]?\d{1,3}(?:\.\d+)?)\s*$""")
    private val COMPONENT = Regex(
        """([NSEW])?\s*(\d{1,3}(?:\.\d+)?)\s*[°\s]\s*(?:(\d{1,2}(?:\.\d+)?)\s*['′\s]\s*)?(?:(\d{1,2}(?:\.\d+)?)\s*["″]?\s*)?([NSEW])?""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(text: String): LatLon? {
        val t = text.trim().replace('，', ',')
        DECIMAL_PAIR.matchEntire(t)?.let { m ->
            val lat = m.groupValues[1].toDouble()
            val lon = m.groupValues[2].toDouble()
            return if (lat in -90.0..90.0 && lon in -180.0..180.0) LatLon(lat, lon) else null
        }
        val parts = COMPONENT.findAll(t.uppercase()).filter { it.value.isNotBlank() && it.groupValues[2].isNotEmpty() }.toList()
        if (parts.size != 2) return null
        var lat: Double? = null
        var lon: Double? = null
        parts.forEachIndexed { i, m ->
            val hemi = (m.groupValues[1].ifEmpty { m.groupValues[5] }).ifEmpty { if (i == 0) "N" else "E" }
            val deg = m.groupValues[2].toDouble()
            val min = m.groupValues[3].toDoubleOrNull() ?: 0.0
            val sec = m.groupValues[4].toDoubleOrNull() ?: 0.0
            if (min >= 60 || sec >= 60) return null
            var v = deg + min / 60 + sec / 3600
            if (hemi == "S" || hemi == "W") v = -v
            if (hemi == "N" || hemi == "S") lat = v else lon = v
        }
        val la = lat ?: return null
        val lo = lon ?: return null
        return if (la in -90.0..90.0 && lo in -180.0..180.0) LatLon(la, lo) else null
    }
}

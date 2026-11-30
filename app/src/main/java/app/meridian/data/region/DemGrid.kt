package app.meridian.data.region

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.floor

/**
 * Memory-mapped terrain elevation grid produced by tools/build_dem.py from CGIAR SRTM 90 m data.
 * Values are metres above mean sea level (EGM96). Typical vertical error is ±10–20 m and summits
 * are under-read because each cell averages ~90 m of terrain, so the UI labels it "terrain (SRTM)".
 */
class DemGrid private constructor(
    private val buffer: ByteBuffer,
    val west: Double, val south: Double, val east: Double, val north: Double,
    val cols: Int, val rows: Int,
) {
    private fun sample(r: Int, c: Int): Int? {
        if (r !in 0 until rows || c !in 0 until cols) return null
        val v = buffer.getShort(HEADER + (r * cols + c) * 2).toInt()
        return if (v == NO_DATA) null else v
    }

    fun contains(lat: Double, lon: Double) = lat in south..north && lon in west..east

    /** Bilinear interpolation between cell centres; null outside coverage or over voids. */
    fun elevation(lat: Double, lon: Double): Double? {
        if (!contains(lat, lon)) return null
        val x = (lon - west) / (east - west) * cols - 0.5
        val y = (north - lat) / (north - south) * rows - 0.5
        val c0 = floor(x).toInt().coerceIn(0, cols - 1)
        val r0 = floor(y).toInt().coerceIn(0, rows - 1)
        val c1 = (c0 + 1).coerceAtMost(cols - 1)
        val r1 = (r0 + 1).coerceAtMost(rows - 1)
        val fx = (x - c0).coerceIn(0.0, 1.0)
        val fy = (y - r0).coerceIn(0.0, 1.0)
        val v00 = sample(r0, c0); val v01 = sample(r0, c1)
        val v10 = sample(r1, c0); val v11 = sample(r1, c1)
        if (v00 == null || v01 == null || v10 == null || v11 == null) {
            return listOfNotNull(v00, v01, v10, v11).takeIf { it.isNotEmpty() }?.average()
        }
        val top = v00 + (v01 - v00) * fx
        val bottom = v10 + (v11 - v10) * fx
        return top + (bottom - top) * fy
    }

    companion object {
        private const val HEADER = 48
        private const val NO_DATA = -32768

        fun open(file: File): DemGrid? = runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val buf = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length()).order(ByteOrder.LITTLE_ENDIAN)
                val magic = ByteArray(4) { buf.get(it) }
                require(String(magic) == "MDEM") { "not a Meridian DEM" }
                require(buf.getInt(4) == 1) { "unsupported DEM version" }
                val grid = DemGrid(
                    buf,
                    west = buf.getDouble(8), south = buf.getDouble(16),
                    east = buf.getDouble(24), north = buf.getDouble(32),
                    cols = buf.getInt(40), rows = buf.getInt(44),
                )
                require(raf.length() >= HEADER + grid.cols.toLong() * grid.rows * 2) { "truncated DEM" }
                grid
            }
        }.getOrNull()
    }
}

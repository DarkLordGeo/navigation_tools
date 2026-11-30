package app.meridian.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.OnNmeaMessageListener
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Satellite as reported by GnssStatus. */
data class Satellite(
    val svid: Int,
    val constellation: String,
    val cn0: Float,
    val usedInFix: Boolean,
    val azimuth: Float,
    val elevation: Float,
)

enum class AltitudeDatum { MSL, ELLIPSOID }

data class Fix(
    val time: Long,
    val lat: Double,
    val lon: Double,
    val horizontalAccuracy: Float?,
    /** Altitude in metres; see [datum]. */
    val altitude: Double?,
    val datum: AltitudeDatum,
    val verticalAccuracy: Float?,
    val speed: Float?,
    val speedAccuracy: Float?,
    val bearing: Float?,
    val elapsedRealtimeNanos: Long,
)

data class GpsState(
    val permission: Boolean = false,
    val providerEnabled: Boolean = true,
    val fix: Fix? = null,
    val satellites: List<Satellite> = emptyList(),
    val gnssAvailable: Boolean = true,
    /** Milliseconds since the last fix, measured on the elapsed-realtime clock. */
    val fixAgeMs: Long? = null,
) {
    val satellitesUsed get() = satellites.count { it.usedInFix }
    val status: FixStatus
        get() = when {
            !permission -> FixStatus.NO_PERMISSION
            !gnssAvailable -> FixStatus.NO_HARDWARE
            !providerEnabled -> FixStatus.DISABLED
            fix == null -> FixStatus.SEARCHING
            (fixAgeMs ?: 0) > STALE_MS -> FixStatus.LOST
            fix.altitude != null && satellitesUsed >= 4 -> FixStatus.FIX_3D
            else -> FixStatus.FIX_2D
        }

    companion object {
        const val STALE_MS = 15_000L
    }
}

enum class FixStatus(val label: String) {
    NO_PERMISSION("NO PERMISSION"),
    NO_HARDWARE("NO GNSS"),
    DISABLED("LOCATION OFF"),
    SEARCHING("SEARCHING"),
    LOST("SIGNAL LOST"),
    FIX_2D("2D FIX"),
    FIX_3D("3D FIX"),
}

/**
 * Raw GNSS through the platform LocationManager's GPS provider only. No fused provider, no
 * network provider and no Google Play services, so positions never depend on a data connection.
 * The flow is cold: hardware is active only while someone collects it.
 */
class LocationSource(private val context: Context) {
    private val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val altitude = MslAltitude(context)

    fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    val hasGnss: Boolean get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS)

    @SuppressLint("MissingPermission")
    fun updates(intervalMs: Long): Flow<GpsState> = callbackFlow {
        if (!hasPermission()) {
            trySend(GpsState(permission = false)); awaitClose { }; return@callbackFlow
        }
        if (!hasGnss) {
            trySend(GpsState(permission = true, gnssAvailable = false)); awaitClose { }; return@callbackFlow
        }
        // Work happens off the main thread: the MSL conversion can read its geoid model from disk.
        val thread = HandlerThread("gnss").apply { start() }
        val handler = Handler(thread.looper)
        var state = GpsState(permission = true, providerEnabled = lm.isProviderEnabled(LocationManager.GPS_PROVIDER))
        lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { last ->
            // Only show a cached fix if it is recent; otherwise it would masquerade as a live position.
            if (ageMs(last) < 120_000) state = state.copy(fix = toFix(last), fixAgeMs = ageMs(last))
        }
        trySend(state)

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                state = state.copy(fix = toFix(location), fixAgeMs = 0, providerEnabled = true)
                trySend(state)
            }
            override fun onProviderEnabled(provider: String) {
                state = state.copy(providerEnabled = true); trySend(state)
            }
            override fun onProviderDisabled(provider: String) {
                state = state.copy(providerEnabled = false, satellites = emptyList()); trySend(state)
            }
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
        }
        val gnss = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                val sats = (0 until status.satelliteCount).map { i ->
                    Satellite(
                        svid = status.getSvid(i),
                        constellation = constellationName(status.getConstellationType(i)),
                        cn0 = status.getCn0DbHz(i),
                        usedInFix = status.usedInFix(i),
                        azimuth = status.getAzimuthDegrees(i),
                        elevation = status.getElevationDegrees(i),
                    )
                }
                val age = state.fix?.let { (android.os.SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / 1_000_000 }
                state = state.copy(satellites = sats, fixAgeMs = age)
                trySend(state)
            }
            override fun onStopped() {
                state = state.copy(satellites = emptyList()); trySend(state)
            }
        }
        val nmea = OnNmeaMessageListener { message, _ -> altitude.onNmea(message) }

        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, intervalMs, 0f, listener, thread.looper)
        lm.registerGnssStatusCallback(gnss, handler)
        if (Build.VERSION.SDK_INT < 34) lm.addNmeaListener(nmea, handler)

        awaitClose {
            lm.removeUpdates(listener)
            lm.unregisterGnssStatusCallback(gnss)
            if (Build.VERSION.SDK_INT < 34) lm.removeNmeaListener(nmea)
            thread.quitSafely()
        }
    }

    private fun ageMs(l: Location) = (android.os.SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000

    private fun toFix(l: Location): Fix {
        val msl = altitude.msl(l)
        return Fix(
            time = l.time,
            lat = l.latitude,
            lon = l.longitude,
            horizontalAccuracy = if (l.hasAccuracy()) l.accuracy else null,
            altitude = msl?.first ?: if (l.hasAltitude()) l.altitude else null,
            datum = if (msl != null) AltitudeDatum.MSL else AltitudeDatum.ELLIPSOID,
            verticalAccuracy = msl?.second ?: if (l.hasVerticalAccuracy()) l.verticalAccuracyMeters else null,
            speed = if (l.hasSpeed()) l.speed else null,
            speedAccuracy = if (l.hasSpeedAccuracy()) l.speedAccuracyMetersPerSecond else null,
            bearing = if (l.hasBearing()) l.bearing else null,
            elapsedRealtimeNanos = l.elapsedRealtimeNanos,
        )
    }

    companion object {
        fun constellationName(type: Int) = when (type) {
            GnssStatus.CONSTELLATION_GPS -> "GPS"
            GnssStatus.CONSTELLATION_GLONASS -> "GLONASS"
            GnssStatus.CONSTELLATION_GALILEO -> "GALILEO"
            GnssStatus.CONSTELLATION_BEIDOU -> "BEIDOU"
            GnssStatus.CONSTELLATION_QZSS -> "QZSS"
            GnssStatus.CONSTELLATION_SBAS -> "SBAS"
            GnssStatus.CONSTELLATION_IRNSS -> "NAVIC"
            else -> "OTHER"
        }
    }
}

/**
 * GNSS chips report height above the WGS84 ellipsoid, which differs from height above sea level by
 * the geoid undulation (about +20 m in Georgia). On Android 14+ the platform's offline geoid model
 * converts it; on older versions the NMEA GGA sentence's geoid separation is used when available.
 * When neither is possible the altitude is returned as ellipsoidal and labelled so in the UI.
 */
private class MslAltitude(private val context: Context) {
    @Volatile private var geoidSeparation: Double? = null
    private val converter: Any? = if (Build.VERSION.SDK_INT >= 34) android.location.altitude.AltitudeConverter() else null

    fun onNmea(message: String) {
        if (!(message.startsWith("\$GPGGA") || message.startsWith("\$GNGGA"))) return
        val f = message.substringBefore('*').split(',')
        // GGA: 9 = altitude MSL, 11 = geoid separation
        f.getOrNull(11)?.toDoubleOrNull()?.let { geoidSeparation = it }
    }

    /** Returns MSL altitude and its accuracy, or null if it cannot be determined. */
    fun msl(l: Location): Pair<Double, Float?>? {
        if (!l.hasAltitude()) return null
        if (Build.VERSION.SDK_INT >= 34) {
            if (!l.hasMslAltitude()) {
                runCatching { (converter as android.location.altitude.AltitudeConverter).addMslAltitudeToLocation(context, l) }
            }
            if (l.hasMslAltitude()) {
                return l.mslAltitudeMeters to (if (l.hasMslAltitudeAccuracy()) l.mslAltitudeAccuracyMeters else null)
            }
            return null
        }
        val sep = geoidSeparation ?: return null
        return (l.altitude - sep) to (if (l.hasVerticalAccuracy()) l.verticalAccuracyMeters else null)
    }
}

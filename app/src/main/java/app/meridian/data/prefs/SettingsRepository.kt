package app.meridian.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.meridian.core.format.AltitudeUnit
import app.meridian.core.format.DistanceUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode { SYSTEM, DARK, LIGHT }
enum class NorthReference { MAGNETIC, TRUE }
enum class GpsRate(val intervalMs: Long, val label: String) {
    FAST(1_000, "1 s"), NORMAL(2_000, "2 s"), SAVER(5_000, "5 s")
}
enum class MapAppearance(val label: String) { AUTO("Match theme"), DARK("Night"), LIGHT("Paper") }
enum class TravelMode(val profile: String, val label: String) { FOOT("foot", "WALK"), CAR("car", "DRIVE") }

data class Settings(
    val theme: ThemeMode = ThemeMode.DARK,
    val distanceUnit: DistanceUnit = DistanceUnit.KILOMETRES,
    val altitudeUnit: AltitudeUnit = AltitudeUnit.METRES,
    val north: NorthReference = NorthReference.TRUE,
    val gpsRate: GpsRate = GpsRate.NORMAL,
    val haptics: Boolean = true,
    val mapAppearance: MapAppearance = MapAppearance.AUTO,
    val rotateMapWithCompass: Boolean = false,
    val travelMode: TravelMode = TravelMode.FOOT,
    val selectedPlaceId: Long? = null,
    /** Offset added to GPS MSL altitude after a manual calibration, metres. */
    val gpsAltitudeOffset: Double = 0.0,
    val gpsAltitudeCalibratedAt: Long? = null,
    /** Sea-level reference pressure for the barometer, hPa. */
    val qnh: Float = 1013.25f,
    val qnhCalibratedAt: Long? = null,
    val onboarded: Boolean = false,
)

private val Context.store by preferencesDataStore("settings")

class SettingsRepository(private val context: Context) {
    private object K {
        val theme = stringPreferencesKey("theme")
        val dist = stringPreferencesKey("distance_unit")
        val alt = stringPreferencesKey("altitude_unit")
        val north = stringPreferencesKey("north")
        val gps = stringPreferencesKey("gps_rate")
        val haptics = booleanPreferencesKey("haptics")
        val map = stringPreferencesKey("map_appearance")
        val rotate = booleanPreferencesKey("rotate_map")
        val travel = stringPreferencesKey("travel_mode")
        val selected = longPreferencesKey("selected_place")
        val gpsOffset = floatPreferencesKey("gps_alt_offset")
        val gpsCalAt = longPreferencesKey("gps_alt_cal_at")
        val qnh = floatPreferencesKey("qnh")
        val qnhAt = longPreferencesKey("qnh_at")
        val onboarded = booleanPreferencesKey("onboarded")
        val schema = intPreferencesKey("schema")
    }

    private inline fun <reified E : Enum<E>> Preferences.enum(key: Preferences.Key<String>, default: E): E =
        this[key]?.let { v -> enumValues<E>().firstOrNull { it.name == v } } ?: default

    val settings: Flow<Settings> = context.store.data.map { p ->
        val d = Settings()
        Settings(
            theme = p.enum(K.theme, d.theme),
            distanceUnit = p.enum(K.dist, d.distanceUnit),
            altitudeUnit = p.enum(K.alt, d.altitudeUnit),
            north = p.enum(K.north, d.north),
            gpsRate = p.enum(K.gps, d.gpsRate),
            haptics = p[K.haptics] ?: d.haptics,
            mapAppearance = p.enum(K.map, d.mapAppearance),
            rotateMapWithCompass = p[K.rotate] ?: d.rotateMapWithCompass,
            travelMode = p.enum(K.travel, d.travelMode),
            selectedPlaceId = p[K.selected],
            gpsAltitudeOffset = (p[K.gpsOffset] ?: 0f).toDouble(),
            gpsAltitudeCalibratedAt = p[K.gpsCalAt],
            qnh = p[K.qnh] ?: d.qnh,
            qnhCalibratedAt = p[K.qnhAt],
            onboarded = p[K.onboarded] ?: false,
        )
    }

    suspend fun setTheme(v: ThemeMode) = context.store.edit { it[K.theme] = v.name }
    suspend fun setDistanceUnit(v: DistanceUnit) = context.store.edit { it[K.dist] = v.name }
    suspend fun setAltitudeUnit(v: AltitudeUnit) = context.store.edit { it[K.alt] = v.name }
    suspend fun setNorth(v: NorthReference) = context.store.edit { it[K.north] = v.name }
    suspend fun setGpsRate(v: GpsRate) = context.store.edit { it[K.gps] = v.name }
    suspend fun setHaptics(v: Boolean) = context.store.edit { it[K.haptics] = v }
    suspend fun setMapAppearance(v: MapAppearance) = context.store.edit { it[K.map] = v.name }
    suspend fun setRotateMap(v: Boolean) = context.store.edit { it[K.rotate] = v }
    suspend fun setTravelMode(v: TravelMode) = context.store.edit { it[K.travel] = v.name }
    suspend fun setOnboarded() = context.store.edit { it[K.onboarded] = true; it[K.schema] = 1 }
    suspend fun selectPlace(id: Long?) = context.store.edit { if (id == null) it.remove(K.selected) else it[K.selected] = id }

    suspend fun setGpsAltitudeOffset(offset: Double?) = context.store.edit {
        if (offset == null) { it.remove(K.gpsOffset); it.remove(K.gpsCalAt) }
        else { it[K.gpsOffset] = offset.toFloat(); it[K.gpsCalAt] = System.currentTimeMillis() }
    }

    suspend fun setQnh(qnh: Float?) = context.store.edit {
        if (qnh == null) { it.remove(K.qnh); it.remove(K.qnhAt) }
        else { it[K.qnh] = qnh; it[K.qnhAt] = System.currentTimeMillis() }
    }
}

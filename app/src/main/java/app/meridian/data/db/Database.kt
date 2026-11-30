package app.meridian.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "saved_place")
data class SavedPlace(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val lat: Double,
    val lon: Double,
    val note: String = "",
    /** Where the coordinates came from, shown so the user can judge them (e.g. "OSM node 5992256084"). */
    val source: String = "",
    /** False until the user has confirmed or edited coordinates that were seeded automatically. */
    val confirmed: Boolean = true,
    val pinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "track")
data class Track(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    val distance: Double = 0.0,
    val gain: Double = 0.0,
    val loss: Double = 0.0,
    val minAltitude: Double? = null,
    val maxAltitude: Double? = null,
    val movingMs: Long = 0,
    val pointCount: Int = 0,
    val finished: Boolean = false,
)

@Entity(
    tableName = "track_point",
    foreignKeys = [ForeignKey(entity = Track::class, parentColumns = ["id"], childColumns = ["trackId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("trackId")],
)
data class TrackPoint(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: Long,
    val time: Long,
    val lat: Double,
    val lon: Double,
    val accuracy: Float?,
    val altitude: Double?,
    val verticalAccuracy: Float?,
    /** Increments after each pause so the map does not join the gap. */
    val segment: Int,
)

@Dao
interface PlaceDao {
    @Query("SELECT * FROM saved_place ORDER BY pinned DESC, name COLLATE NOCASE")
    fun all(): Flow<List<SavedPlace>>

    @Query("SELECT * FROM saved_place WHERE id = :id")
    fun observe(id: Long): Flow<SavedPlace?>

    @Query("SELECT * FROM saved_place WHERE id = :id")
    suspend fun get(id: Long): SavedPlace?

    @Query("SELECT COUNT(*) FROM saved_place")
    suspend fun count(): Int

    @Insert suspend fun insert(p: SavedPlace): Long
    @Update suspend fun update(p: SavedPlace)

    @Query("DELETE FROM saved_place WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface TrackDao {
    @Query("SELECT * FROM track WHERE finished = 1 ORDER BY startedAt DESC")
    fun history(): Flow<List<Track>>

    @Query("SELECT * FROM track WHERE id = :id")
    fun observe(id: Long): Flow<Track?>

    @Query("SELECT * FROM track WHERE id = :id")
    suspend fun get(id: Long): Track?

    @Query("SELECT * FROM track WHERE finished = 0 ORDER BY startedAt DESC LIMIT 1")
    suspend fun unfinished(): Track?

    @Insert suspend fun insert(t: Track): Long
    @Update suspend fun update(t: Track)
    @Insert suspend fun insertPoint(p: TrackPoint): Long

    @Query("SELECT * FROM track_point WHERE trackId = :trackId ORDER BY time")
    suspend fun points(trackId: Long): List<TrackPoint>

    @Query("SELECT * FROM track_point WHERE trackId = :trackId ORDER BY time")
    fun observePoints(trackId: Long): Flow<List<TrackPoint>>

    @Query("DELETE FROM track WHERE id = :id")
    suspend fun delete(id: Long)
}

@Database(entities = [SavedPlace::class, Track::class, TrackPoint::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun places(): PlaceDao
    abstract fun tracks(): TrackDao

    companion object {
        fun create(context: Context) = Room.databaseBuilder(context, AppDatabase::class.java, "meridian.db").build()
    }
}

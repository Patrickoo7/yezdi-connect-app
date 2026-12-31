package com.yezdiconnect.app.rides

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface RideDao {
    @Insert suspend fun insert(ride: Ride): Long
    @Update suspend fun update(ride: Ride)
    @Insert suspend fun insertPoint(vararg points: RidePoint)

    @Query("SELECT * FROM rides WHERE id = :id") suspend fun ride(id: Long): Ride?
    @Query("SELECT * FROM rides WHERE endedAt IS NOT NULL ORDER BY startedAt DESC") fun finishedRides(): Flow<List<Ride>>
    @Query("SELECT * FROM rides WHERE id = :id") fun observeRide(id: Long): Flow<Ride?>
    @Query("SELECT * FROM ride_points WHERE rideId = :rideId ORDER BY time") fun points(rideId: Long): Flow<List<RidePoint>>
    @Query("DELETE FROM ride_points WHERE rideId = :rideId AND time > :time") suspend fun deletePointsAfter(rideId: Long, time: Long)
    @Query("DELETE FROM rides WHERE id = :id") suspend fun delete(id: Long)
    /** Rides never saved: left open, or closed with no distance by version 0.4.0. Includes the ride being recorded. */
    @Query("SELECT * FROM rides WHERE endedAt IS NULL OR distanceMeters = 0") suspend fun unfinished(): List<Ride>
    /** The newest point of all finished ones at 10 km/h or more, for finding where the bike was left. Slower ones can be from walking. */
    @Query("SELECT p.* FROM ride_points p JOIN rides r ON r.id = p.rideId WHERE r.endedAt IS NOT NULL AND p.speedKmh >= 10 ORDER BY p.time DESC LIMIT 1")
    suspend fun lastRiddenPoint(): RidePoint?

    @Insert suspend fun insertFillUp(fillUp: FillUp): Long
    @Query("SELECT * FROM fill_ups ORDER BY odometerKm DESC") fun fillUps(): Flow<List<FillUp>>
    @Query("DELETE FROM fill_ups WHERE id = :id") suspend fun deleteFillUp(id: Long)
}

@Database(entities = [Ride::class, RidePoint::class, FillUp::class], version = 2, exportSchema = false)
abstract class RideDatabase : RoomDatabase() {
    abstract fun rides(): RideDao

    companion object {
        /** Version 2 adds the fill-up log; existing rides are kept. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `fill_ups` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`time` INTEGER NOT NULL, `odometerKm` REAL NOT NULL, `litres` REAL NOT NULL, `fullTank` INTEGER NOT NULL)",
                )
            }
        }

        fun create(context: Context): RideDatabase =
            Room.databaseBuilder(context, RideDatabase::class.java, "rides.db")
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}

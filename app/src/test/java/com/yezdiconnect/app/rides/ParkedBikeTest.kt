package com.yezdiconnect.app.rides

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.map.googleMapsOnFoot
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ParkedBikeTest {
    private val app = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val db = Room.inMemoryDatabaseBuilder(app, RideDatabase::class.java).build()
    private val dao = db.rides()
    private val recorder = RideRecorder(dao)

    @After fun close() = db.close()

    private suspend fun insertRide(
        startedAt: Long,
        endedAt: Long?,
        distanceMeters: Double = 0.0,
        lastLat: Double,
        lastLng: Double,
        lastTime: Long,
    ): Long {
        val id = dao.insert(Ride(startedAt = startedAt, endedAt = endedAt, distanceMeters = distanceMeters))
        dao.insertPoint(RidePoint(rideId = id, time = startedAt, lat = lastLat - 0.0020, lng = lastLng, speedKmh = 30.0, accuracyMeters = 5f))
        dao.insertPoint(RidePoint(rideId = id, time = lastTime, lat = lastLat, lng = lastLng, speedKmh = 30.0, accuracyMeters = 5f))
        return id
    }

    @Test fun `the place is kept in its own preferences, also for a new instance`() {
        val bike = ParkedBike(app)
        assertNull(bike.place.value)

        val seen = Seen(123_456L, 18.520412, 73.856789)
        bike.at(seen)
        assertEquals(seen, bike.place.value)
        assertEquals(seen, ParkedBike(app).place.value)

        app.getSharedPreferences("parked", Context.MODE_PRIVATE).edit().clear().commit()
        assertNull(ParkedBike(app).place.value)
    }

    @Test fun `after a ride that Android cut off, its last point is the place`() = runBlocking {
        val bike = ParkedBike(app)
        val old = Seen(1_000L, 18.5000, 73.8000)
        bike.at(old)

        insertRide(startedAt = 10_000L, endedAt = null, lastLat = 18.5250, lastLng = 73.8600, lastTime = 50_000L)
        val cutOff = recorder.recoverUnfinished()
        assertTrue(cutOff)

        bike.fromRides(dao, cutOff = cutOff)
        val expected = Seen(50_000L, 18.5250, 73.8600)
        assertEquals(expected, bike.place.value)
        assertEquals(expected, ParkedBike(app).place.value)
    }

    @Test fun `rides from before the update give the first place`() = runBlocking {
        val bike = ParkedBike(app)
        bike.fromRides(dao, cutOff = false)
        assertNull(bike.place.value)

        insertRide(startedAt = 10_000L, endedAt = 20_000L, distanceMeters = 300.0, lastLat = 18.5100, lastLng = 73.8100, lastTime = 20_000L)
        insertRide(startedAt = 30_000L, endedAt = 60_000L, distanceMeters = 300.0, lastLat = 18.5300, lastLng = 73.8600, lastTime = 60_000L)
        // A ride currently being recorded doesn't count as parked yet.
        insertRide(startedAt = 70_000L, endedAt = null, lastLat = 18.5900, lastLng = 73.9000, lastTime = 80_000L)

        bike.fromRides(dao, cutOff = false)
        val expected = Seen(60_000L, 18.5300, 73.8600)
        assertEquals(expected, bike.place.value)
        assertEquals(expected, ParkedBike(app).place.value)
    }

    @Test fun `a place that is known stays`() = runBlocking {
        insertRide(startedAt = 10_000L, endedAt = 60_000L, distanceMeters = 300.0, lastLat = 18.5300, lastLng = 73.8600, lastTime = 60_000L)
        val bike = ParkedBike(app)
        val known = Seen(55_000L, 18.5200, 73.8500)
        bike.at(known)

        bike.fromRides(dao, cutOff = false)
        assertEquals(known, bike.place.value)
        assertEquals(known, ParkedBike(app).place.value)
    }

    @Test fun `googleMapsOnFoot formats six decimals with dot in any locale`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals(
                "https://www.google.com/maps/dir/?api=1&destination=18.520400,73.856700&travelmode=walking",
                googleMapsOnFoot(18.5204, 73.8567).toString(),
            )
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun `the walk after parking doesn't move the bike`() = runBlocking {
        val id = insertRide(startedAt = 10_000L, endedAt = null, lastLat = 18.5250, lastLng = 73.8600, lastTime = 50_000L)
        dao.insertPoint(RidePoint(rideId = id, time = 400_000L, lat = 18.5280, lng = 73.8600, speedKmh = 5.0, accuracyMeters = 5f))
        val cutOff = recorder.recoverUnfinished()

        val bike = ParkedBike(app)
        bike.fromRides(dao, cutOff = cutOff)
        assertEquals("the last point on the bike", Seen(50_000L, 18.5250, 73.8600), bike.place.value)

        // What the bike's Bluetooth said when it went is newer, and closer.
        val known = Seen(55_000L, 18.5252, 73.8601)
        bike.at(known)
        bike.fromRides(dao, cutOff = true)
        assertEquals(known, bike.place.value)
    }
}

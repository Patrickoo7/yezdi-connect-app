package com.yezdiconnect.app.rides

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class RideRecorderTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), RideDatabase::class.java).build()
    private val dao = db.rides()
    private val recorder = RideRecorder(dao)

    @After fun close() = db.close()

    // Points 100 m apart, 10 s apart.
    private fun time(i: Int) = 10_000L + i * 10_000L
    private fun lat(i: Int) = 18.5200 + i * 0.0009

    private suspend fun rideWithPoints(ride: Ride): Long {
        val id = dao.insert(ride)
        listOf(30.0, 31.0, 34.0, 33.0, 32.0).forEachIndexed { i, speed ->
            dao.insertPoint(RidePoint(rideId = id, time = time(i), lat = lat(i), lng = 73.85, speedKmh = speed, accuracyMeters = 5f))
        }
        return id
    }

    private suspend fun fix(i: Int, speedKmh: Double?) = recorder.onLocation(time(i), lat(i), 73.85, speedKmh, 5f)

    private suspend fun assertRebuilt(id: Long) {
        val ride = dao.ride(id)!!
        assertEquals(400.0, ride.distanceMeters, 2.0)
        assertEquals(time(4), ride.endedAt)
        assertEquals(34.0, ride.maxSpeedKmh, 0.0)
    }

    @Test fun unfinishedRideIsRebuiltFromItsPoints() = runBlocking {
        val id = rideWithPoints(Ride(startedAt = time(0)))
        recorder.recoverUnfinished()
        assertRebuilt(id)
    }

    @Test fun rideClosedWithoutDistanceByAnOldVersionIsRebuilt() = runBlocking {
        val id = rideWithPoints(Ride(startedAt = time(0), endedAt = 9_999_999L))
        recorder.recoverUnfinished()
        assertRebuilt(id)
    }

    @Test fun unfinishedRideWithoutPointsIsRemoved() = runBlocking {
        val id = dao.insert(Ride(startedAt = time(0)))
        recorder.recoverUnfinished()
        assertNull(dao.ride(id))
    }

    @Test fun savedRideIsLeftAlone() = runBlocking {
        val saved = Ride(startedAt = 1L, endedAt = 2L, distanceMeters = 5_000.0, maxSpeedKmh = 80.0)
        val id = dao.insert(saved)
        recorder.recoverUnfinished()
        assertEquals(saved.copy(id = id), dao.ride(id))
    }

    @Test fun recoveryNeverTouchesTheRideBeingRecorded() = runBlocking {
        recorder.start(time(0))
        recorder.recoverUnfinished()
        val live = recorder.live.value
        assertNotNull(live)
        assertNull(dao.ride(live!!.rideId)!!.endedAt)
    }

    @Test fun doubleStartMakesOneRide() = runBlocking {
        coroutineScope {
            launch { recorder.start(time(0)) }
            launch { recorder.start(time(0)) }
        }
        assertEquals(1, dao.unfinished().size)
    }

    @Test fun shortRideIsNotKept() = runBlocking {
        recorder.start(time(0))
        val id = recorder.live.value!!.rideId
        fix(0, 0.0)
        assertFalse(recorder.stop(time(1)))
        assertNull(dao.ride(id))
    }

    @Test fun realRideIsKept() = runBlocking {
        recorder.start(time(0))
        val id = recorder.live.value!!.rideId
        for (i in 0..2) fix(i, 36.0)
        assertTrue(recorder.stop(time(3)))
        assertEquals(200.0, dao.finishedRides().first().single { it.id == id }.distanceMeters, 1.0)
    }

    @Test fun fixWithoutSpeedShowsUnknownAndStillCounts() = runBlocking {
        recorder.start(time(0))
        fix(0, 40.0)
        fix(1, null)
        val live = recorder.live.value!!
        assertNull(live.speedKmh)
        assertEquals(100.0, live.distanceMeters, 1.0)
        assertEquals(40.0, live.maxSpeedKmh, 0.0)
        assertEquals(listOf(40.0, 0.0), dao.points(live.rideId).first().map { it.speedKmh })
    }

    /** Twenty seconds in which the position jumps 5.6 m to and fro. */
    private suspend fun wander(speedKmh: Double) {
        for (i in 0..20) recorder.onLocation(time(0) + i * 1_000L, lat(0) + (i % 2) * 0.00005, 73.85, speedKmh, 5f)
    }

    @Test fun wanderingGpsAtATrafficLightAddsNoDistance() = runBlocking {
        recorder.start(time(0))
        wander(speedKmh = 0.7)
        val live = recorder.live.value!!
        assertEquals(0.0, live.distanceMeters, 0.0)
        assertEquals(1, live.path.size)
        // Nothing is lost: once the bike moves, the distance counts from the last point.
        fix(3, 30.0)
        assertEquals(300.0, recorder.live.value!!.distanceMeters, 1.0)
    }

    @Test fun slowWalkingStillCounts() = runBlocking {
        recorder.start(time(0))
        wander(speedKmh = 3.0)
        assertEquals(111.0, recorder.live.value!!.distanceMeters, 1.0)
    }

    @Test fun lostSignalClearsOnlyTheSpeed() = runBlocking {
        recorder.start(time(0))
        fix(0, 40.0)
        fix(1, 40.0)
        val before = recorder.live.value!!
        recorder.onSignalLost()
        assertEquals(before.copy(speedKmh = null), recorder.live.value)
        assertEquals(40.0, before.maxSpeedKmh, 0.0)
    }
}

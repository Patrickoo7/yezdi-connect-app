package com.yezdiconnect.app.rides

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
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
        assertTrue(recorder.stop(time(2)))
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

    @Test fun `under a roof the bike's own 0 kmh counts, not what GPS makes up`() = runBlocking {
        recorder.start(time(0))
        for (i in 0..4) recorder.onLocation(time(i), lat(i), 73.85, 30.0, 5f, bikeKmh = 0)
        val underRoof = recorder.live.value!!
        assertEquals(0.0, underRoof.distanceMeters, 0.0)
        assertEquals(0.0, underRoof.maxSpeedKmh, 0.0)
        assertEquals(0.0, underRoof.speedKmh!!, 0.0)
        assertEquals(1, underRoof.path.size)
        assertFalse(recorder.stop(time(5)))

        // Without bikeKmh everything stays as it is.
        recorder.start(time(10))
        for (i in 0..4) recorder.onLocation(time(10 + i), lat(i), 73.85, 30.0, 5f)
        val gpsOnly = recorder.live.value!!
        assertEquals(400.0, gpsOnly.distanceMeters, 2.0)
        assertEquals(30.0, gpsOnly.maxSpeedKmh, 0.0)
        assertEquals(30.0, gpsOnly.speedKmh!!, 0.0)
        assertTrue(recorder.stop(time(15)))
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

    @Test(timeout = 10_000) fun `a point that is still being saved when a short ride is deleted can't crash the app`() = runBlocking {
        val inserting = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val slowDao = object : RideDao by dao {
            override suspend fun insertPoint(vararg points: RidePoint) {
                inserting.complete(Unit)
                gate.await()
                dao.insertPoint(*points)
            }
        }
        val slow = RideRecorder(slowDao)
        slow.start(time(0))
        val id = slow.live.value!!.rideId
        val saving = launch { repeat(RideRecorder.PACKET) { slow.onLocation(time(0) + it * 1_000L, lat(0) + it * 0.00005, 73.85, 20.0, 5f) } }
        inserting.await()
        val stopping = launch { slow.stop(time(1)) }
        withTimeoutOrNull(100) { stopping.join() }
        // A second fix arriving while stop() waits for the lock must not insert after the ride is gone either.
        val late = launch { slow.onLocation(time(0) + 20_000L, lat(0) + 0.0008, 73.85, 20.0, 5f) }
        yield()
        gate.complete(Unit)
        saving.join()
        stopping.join()
        late.join()
        assertNull(dao.ride(id))
    }

    @Test fun `points are saved in packets, and the rest when the ride ends`() = runBlocking {
        recorder.start(time(0))
        val id = recorder.live.value!!.rideId
        for (i in 0 until RideRecorder.PACKET - 1) recorder.onLocation(time(i), lat(i), 73.85, 30.0, 5f, bikeKmh = 41)
        assertEquals(0, dao.points(id).first().size)
        fix(RideRecorder.PACKET - 1, 41.0)
        assertEquals("the bike's own speed", List(RideRecorder.PACKET) { 41.0 }, dao.points(id).first().map { it.speedKmh })
        fix(RideRecorder.PACKET, 30.0)
        assertTrue(recorder.stop(time(RideRecorder.PACKET + 1)))
        assertEquals(RideRecorder.PACKET + 1, dao.points(id).first().size)
    }

    @Test(timeout = 10_000) fun `a position that comes while a ride is being saved gets into no ride`() = runBlocking {
        val saving = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val slowDao = object : RideDao by dao {
            override suspend fun insertPoint(vararg points: RidePoint) {
                saving.complete(Unit)
                gate.await()
                dao.insertPoint(*points)
            }
        }
        val slow = RideRecorder(slowDao)
        slow.start(time(0))
        slow.onLocation(time(0), lat(0), 73.85, 30.0, 5f)
        val stopping = launch { slow.stop(time(1)) }
        saving.await()
        slow.onLocation(time(0) + 2_000L, lat(0) + 0.0002, 73.85, 30.0, 5f)
        gate.complete(Unit)
        stopping.join()

        slow.start(time(2))
        val next = slow.live.value!!.rideId
        for (i in 2..4) slow.onLocation(time(i), lat(i), 73.85, 30.0, 5f)
        assertTrue(slow.stop(time(5)))
        assertEquals(listOf(time(2), time(3), time(4)), dao.points(next).first().map { it.time })
    }

    @Test fun `a walk after parking isn't part of a ride that ends by itself`() = runBlocking {
        recorder.start(time(0))
        val id = recorder.live.value!!.rideId
        for (i in 0..4) fix(i, 30.0 + i)
        for (i in 1..10) {
            recorder.onLocation(time(4) + i * 10_000L, lat(4) + i * 0.000126, 73.85, 5.0, 5f)
        }
        assertEquals(15, dao.points(id).first().size)
        assertTrue(recorder.stopParked())
        assertNull(recorder.live.value)
        val ride = dao.ride(id)!!
        assertEquals(400.0, ride.distanceMeters, 2.0)
        assertEquals(time(4), ride.endedAt)
        assertEquals(34.0, ride.maxSpeedKmh, 0.0)
        assertEquals(5, dao.points(id).first().size)
    }

    @Test fun `a ride that ends by itself keeps its last positions`() = runBlocking {
        recorder.start(time(0))
        val id = recorder.live.value!!.rideId
        for (i in 0..4) fix(i, 30.0) // less than a packet
        assertTrue(recorder.stopParked())
        assertEquals(5, dao.points(id).first().size)
        assertEquals(400.0, dao.ride(id)!!.distanceMeters, 2.0)
    }

    @Test fun `with the bike's Bluetooth there, standing counts as riding`() = runBlocking {
        recorder.start(time(0))
        recorder.onLocation(time(0), lat(0), 73.85, 0.0, 5f, bikeKmh = null)
        assertNull(recorder.rode)
        assertNull(recorder.parked)

        // Before any accurate fix, poor accuracy is ignored even with the bike's Bluetooth there.
        recorder.onLocation(time(0) + 1_000L, lat(0), 73.85, 0.0, RideMath.MAX_ACCURACY_M + 1f, bikeKmh = 0)
        assertNull(recorder.rode)
        assertNull(recorder.parked)

        recorder.onLocation(time(1), lat(0), 73.85, 0.0, 5f, bikeKmh = 0)
        assertEquals(Seen(time(1), lat(0), 73.85), recorder.rode)
        assertEquals(Seen(time(1), lat(0), 73.85), recorder.parked)

        // Without the bike's Bluetooth, poor accuracy is ignored completely.
        recorder.onLocation(time(1) + 5_000L, lat(1), 73.85, 30.0, RideMath.MAX_ACCURACY_M + 1f, bikeKmh = null)
        assertEquals(Seen(time(1), lat(0), 73.85), recorder.rode)
        assertEquals(Seen(time(1), lat(0), 73.85), recorder.parked)

        // With the bike's Bluetooth, poor accuracy keeps the last good place and only moves the time on.
        recorder.onLocation(time(2), lat(1), 73.85, 30.0, RideMath.MAX_ACCURACY_M + 1f, bikeKmh = 30)
        assertEquals(Seen(time(2), lat(0), 73.85), recorder.rode)
        assertEquals(Seen(time(2), lat(0), 73.85), recorder.parked)

        // Readable after stopping until the next ride starts.
        recorder.stop(time(3))
        assertEquals(Seen(time(2), lat(0), 73.85), recorder.parked)
        recorder.start(time(4))
        assertNull(recorder.rode)
        assertNull(recorder.parked)
    }

    @Test fun `with the bike's Bluetooth there, standing counts as riding, but the place stays`() = runBlocking {
        recorder.start(time(0))
        recorder.onLocation(time(0), lat(0), 73.85, 30.0, 5f, bikeKmh = 30)
        assertEquals(Seen(time(0), lat(0), 73.85), recorder.rode)
        assertEquals(Seen(time(0), lat(0), 73.85), recorder.parked)

        // Standing still while GPS wanders to B (with good accuracy): place stays at A, time moves on.
        recorder.onLocation(time(1), lat(1), 73.85, 30.0, 5f, bikeKmh = 0)
        assertEquals(Seen(time(1), lat(0), 73.85), recorder.rode)
        assertEquals(Seen(time(1), lat(0), 73.85), recorder.parked)

        // Same with poor GPS accuracy while standing under a roof.
        recorder.onLocation(time(2), lat(2), 73.85, 30.0, RideMath.MAX_ACCURACY_M + 1f, bikeKmh = 0)
        assertEquals(Seen(time(2), lat(0), 73.85), recorder.rode)
        assertEquals(Seen(time(2), lat(0), 73.85), recorder.parked)

        // Once the bike moves again with good accuracy, the place moves on too.
        recorder.onLocation(time(3), lat(3), 73.85, 25.0, 5f, bikeKmh = 25)
        assertEquals(Seen(time(3), lat(3), 73.85), recorder.rode)
        assertEquals(Seen(time(3), lat(3), 73.85), recorder.parked)
    }

    @Test fun `a train after parking doesn't move the parked bike`() = runBlocking {
        recorder.start(time(0))
        recorder.onLocation(time(0), lat(0), 73.85, 30.0, 5f, bikeKmh = 30)
        recorder.onLocation(time(1), lat(1), 73.85, 0.0, 5f, bikeKmh = 0)
        recorder.onLocation(time(2), lat(2), 73.85, 60.0, 5f, bikeKmh = null)
        assertEquals(Seen(time(2), lat(2), 73.85), recorder.rode)
        assertEquals(Seen(time(1), lat(0), 73.85), recorder.parked)

        // Without Bluetooth during a ride, parked falls back to rode.
        recorder.stop(time(3))
        recorder.start(time(4))
        recorder.onLocation(time(4), lat(0), 73.85, 10.0, 5f, bikeKmh = null)
        recorder.onLocation(time(5), lat(1), 73.85, 5.0, 5f, bikeKmh = null)
        assertEquals(Seen(time(4), lat(0), 73.85), recorder.rode)
        assertEquals(Seen(time(4), lat(0), 73.85), recorder.parked)
    }

    @Test fun `recoverUnfinished tells whether it kept a rebuilt ride`() = runBlocking {
        assertFalse(recorder.recoverUnfinished())
        val empty = dao.insert(Ride(startedAt = time(0)))
        assertFalse(recorder.recoverUnfinished())
        assertNull(dao.ride(empty))

        val real = rideWithPoints(Ride(startedAt = time(0)))
        val secondEmpty = dao.insert(Ride(startedAt = time(5)))
        assertTrue(recorder.recoverUnfinished())
        assertRebuilt(real)
        assertNull(dao.ride(secondEmpty))
        assertFalse(recorder.recoverUnfinished())
    }
}

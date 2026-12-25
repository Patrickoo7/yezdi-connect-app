package com.yezdiconnect.app.rides

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Live state of the ride being recorded, for the map screen. */
data class LiveRide(
    val rideId: Long,
    val startedAt: Long,
    val distanceMeters: Double,
    val speedKmh: Double?,
    val maxSpeedKmh: Double,
    val path: List<Pair<Double, Double>>,
)

/** Accumulates GPS fixes into a ride and saves them. Used by [RideTrackingService]. */
class RideRecorder(private val dao: RideDao) {
    private val _live = MutableStateFlow<LiveRide?>(null)
    val live: StateFlow<LiveRide?> = _live.asStateFlow()

    private var lastAccepted: RidePoint? = null

    // Start, stop and recovery suspend on the database; they must not interleave.
    private val mutex = Mutex()

    suspend fun start(now: Long) = mutex.withLock {
        if (_live.value != null) return@withLock
        rebuildUnfinished()
        val id = dao.insert(Ride(startedAt = now))
        lastAccepted = null
        _live.value = LiveRide(id, now, 0.0, null, 0.0, emptyList())
    }

    suspend fun onLocation(time: Long, lat: Double, lng: Double, speedKmh: Double?, accuracyMeters: Float) {
        val live = _live.value ?: return
        val prev = lastAccepted
        val step = if (prev == null) 0.0 else RideMath.usableStep(prev.lat, prev.lng, prev.time, lat, lng, time, accuracyMeters)
        val accept = prev == null && accuracyMeters <= RideMath.MAX_ACCURACY_M || step > 0.0

        _live.value = live.copy(
            speedKmh = speedKmh,
            distanceMeters = live.distanceMeters + step,
            maxSpeedKmh = if (accept) maxOf(live.maxSpeedKmh, speedKmh ?: 0.0) else live.maxSpeedKmh,
            path = if (accept) live.path + (lat to lng) else live.path,
        )
        if (accept) {
            val point = RidePoint(rideId = live.rideId, time = time, lat = lat, lng = lng, speedKmh = speedKmh ?: 0.0, accuracyMeters = accuracyMeters)
            // Update before the (suspending) insert, so a fix arriving meanwhile measures from this one.
            lastAccepted = point
            dao.insertPoint(point)
        }
    }

    /** No GPS fix for a while: the last speed no longer means anything. */
    fun onSignalLost() = _live.update { it?.copy(speedKmh = null) }

    /** Ends the ride. False when it was too short to keep. */
    suspend fun stop(now: Long): Boolean = mutex.withLock {
        val live = _live.value ?: return@withLock true
        _live.value = null
        lastAccepted = null
        save(Ride(live.rideId, live.startedAt, now, live.distanceMeters, live.maxSpeedKmh))
    }

    /** Rebuilds rides that ended without being saved (the phone closed the app mid-ride) from their stored GPS points. */
    suspend fun recoverUnfinished() = mutex.withLock { rebuildUnfinished() }

    private suspend fun rebuildUnfinished() {
        for (ride in dao.unfinished()) {
            if (ride.id == _live.value?.rideId) continue
            val points = dao.points(ride.id).first()
            save(
                ride.copy(
                    endedAt = points.lastOrNull()?.time,
                    // The stored points were already filtered while recording.
                    distanceMeters = points.zipWithNext { a, b -> RideMath.haversineMeters(a.lat, a.lng, b.lat, b.lng) }.sum(),
                    maxSpeedKmh = points.maxOfOrNull { it.speedKmh } ?: 0.0,
                ),
            )
        }
    }

    /** Keeps a ride, or removes it when it is too short to be one. */
    private suspend fun save(ride: Ride): Boolean {
        val keep = ride.distanceMeters >= MIN_RIDE_METERS
        if (keep) dao.update(ride) else dao.delete(ride.id)
        return keep
    }

    companion object { const val MIN_RIDE_METERS = 100.0 }
}

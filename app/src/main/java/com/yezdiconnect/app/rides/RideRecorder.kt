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

/** How regularly GPS reports, for the diagnostics file. [first] and [last] are the times of the fixes. */
data class GpsPace(val fixes: Int = 0, val withSpeed: Int = 0, val first: Long = 0, val last: Long = 0, val longestGap: Long = 0) {
    fun plus(time: Long, hasSpeed: Boolean) = GpsPace(
        fixes = fixes + 1,
        withSpeed = if (hasSpeed) withSpeed + 1 else withSpeed,
        first = if (fixes == 0) time else first,
        last = time,
        longestGap = if (fixes == 0) 0 else maxOf(longestGap, time - last),
    )

    override fun toString() = if (fixes == 0) "no position yet" else
        "$fixes positions in ${(last - first) / 1000} s, longest gap ${longestGap / 1000}.${longestGap % 1000 / 100} s, $withSpeed with speed"
}

/** A position and when the phone saw it, for parking detection. */
data class Seen(val time: Long, val lat: Double, val lng: Double)

/** Accumulates GPS fixes into a ride and saves them. Used by [RideTrackingService]. */
class RideRecorder(private val dao: RideDao) {
    private val _live = MutableStateFlow<LiveRide?>(null)
    val live: StateFlow<LiveRide?> = _live.asStateFlow()

    private var lastAccepted: RidePoint? = null

    /** Points that aren't in the database yet. If Android closes the app, a ride loses these last seconds. */
    private val unsaved = mutableListOf<RidePoint>()

    /** Of the ride being recorded, or else of the last one. */
    var gpsPace = GpsPace()
        private set

    /** Last position on the bike during this ride (or the last one): at 10 km/h or more, or with its Bluetooth there. */
    var rode: Seen? = null
        private set

    private var withBike: Seen? = null

    /** Where the bike was last seen: with its Bluetooth there, or else [rode]. A train after parking is fast too. */
    val parked: Seen? get() = withBike ?: rode

    // Start, stop, point inserts and recovery suspend on the database; they must not interleave.
    private val mutex = Mutex()

    suspend fun start(now: Long) = mutex.withLock {
        if (_live.value != null) return@withLock
        rebuildUnfinished()
        val id = dao.insert(Ride(startedAt = now))
        lastAccepted = null
        gpsPace = GpsPace()
        rode = null
        withBike = null
        _live.value = LiveRide(id, now, 0.0, null, 0.0, emptyList())
    }

    suspend fun onLocation(
        time: Long,
        lat: Double,
        lng: Double,
        speedKmh: Double?,
        accuracyMeters: Float,
        bikeKmh: Int? = null,
    ) {
        val live = _live.value ?: return
        // The bike's own speed is right even under a roof, where GPS makes one up.
        val speed = bikeKmh?.toDouble() ?: speedKmh
        val accurate = accuracyMeters <= RideMath.MAX_ACCURACY_M
        gpsPace = gpsPace.plus(time, hasSpeed = speedKmh != null)
        if (bikeKmh != null || (accurate && speed != null && speed >= RIDING_KMH)) {
            // Standing still, GPS wanders, most of all under a roof. So the place is where the bike last moved.
            val moved = accurate && (speed ?: 0.0) >= STANDING_KMH
            val here = rode?.takeUnless { moved }?.copy(time = time)
                ?: if (accurate) Seen(time, lat, lng) else null
            if (here != null) {
                rode = here
                if (bikeKmh != null) withBike = here
            }
        }
        val prev = lastAccepted
        // GPS wanders by some metres at a traffic light. Such steps aren't lost: the next fix on the move measures from [prev].
        val standing = speed != null && speed < STANDING_KMH
        val step = if (prev == null || standing) 0.0 else RideMath.usableStep(prev.lat, prev.lng, prev.time, lat, lng, time, accuracyMeters)
        val accept = prev == null && accurate || step > 0.0

        _live.value = live.copy(
            speedKmh = speed,
            distanceMeters = live.distanceMeters + step,
            maxSpeedKmh = if (accept) maxOf(live.maxSpeedKmh, speed ?: 0.0) else live.maxSpeedKmh,
            path = if (accept) live.path + (lat to lng) else live.path,
        )
        if (accept) {
            val point = RidePoint(rideId = live.rideId, time = time, lat = lat, lng = lng, speedKmh = speed ?: 0.0, accuracyMeters = accuracyMeters)
            // Update before the (suspending) insert, so a fix arriving meanwhile measures from this one.
            lastAccepted = point
            // Short rides are deleted in stop(); inserting a point after that fails the foreign key.
            unsaved += point
            if (unsaved.size >= PACKET) mutex.withLock { if (_live.value?.rideId == live.rideId) saveUnsaved() }
        }
    }

    /** No GPS fix for a while: the last speed no longer means anything. */
    fun onSignalLost() = _live.update { it?.copy(speedKmh = null) }

    /** Ends the ride. False when it was too short to keep. */
    suspend fun stop(now: Long): Boolean = mutex.withLock {
        val live = _live.value ?: return@withLock true
        _live.value = null
        lastAccepted = null
        saveUnsaved()
        save(Ride(live.rideId, live.startedAt, now, live.distanceMeters, live.maxSpeedKmh))
    }

    /** Ends a ride that ended by itself after parking, cutting off the walk afterwards. False when it was too short to keep. */
    suspend fun stopParked(): Boolean = mutex.withLock {
        val live = _live.value ?: return@withLock true
        _live.value = null
        lastAccepted = null
        val end = rode?.time ?: live.startedAt
        saveUnsaved()
        dao.deletePointsAfter(live.rideId, end)
        saveFromPoints(Ride(live.rideId, live.startedAt), endedAt = end)
    }

    /** Rebuilds rides that ended without being saved (the phone closed the app mid-ride) from their stored GPS points. True if any was kept. */
    suspend fun recoverUnfinished(): Boolean = mutex.withLock { rebuildUnfinished() }

    private suspend fun rebuildUnfinished(): Boolean {
        var kept = false
        for (ride in dao.unfinished()) {
            if (ride.id == _live.value?.rideId) continue
            if (saveFromPoints(ride)) kept = true
        }
        return kept
    }

    private suspend fun saveFromPoints(ride: Ride, endedAt: Long? = null): Boolean {
        val points = dao.points(ride.id).first()
        return save(
            ride.copy(
                endedAt = endedAt ?: points.lastOrNull()?.time,
                // The stored points were already filtered while recording.
                distanceMeters = points.zipWithNext { a, b -> RideMath.haversineMeters(a.lat, a.lng, b.lat, b.lng) }.sum(),
                maxSpeedKmh = points.maxOfOrNull { it.speedKmh } ?: 0.0,
            ),
        )
    }

    private suspend fun saveUnsaved() {
        val points = unsaved.toTypedArray()
        unsaved.clear()
        dao.insertPoint(*points)
    }

    /** Keeps a ride, or removes it when it is too short to be one. */
    private suspend fun save(ride: Ride): Boolean {
        val keep = ride.distanceMeters >= MIN_RIDE_METERS
        if (keep) dao.update(ride) else dao.delete(ride.id)
        return keep
    }

    companion object {
        const val MIN_RIDE_METERS = 100.0
        /** About 15 seconds of riding. */
        const val PACKET = 15
        private const val STANDING_KMH = 2.0
        private const val RIDING_KMH = 10.0
    }
}

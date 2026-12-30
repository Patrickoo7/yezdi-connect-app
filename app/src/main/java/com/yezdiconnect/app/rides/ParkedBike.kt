package com.yezdiconnect.app.rides

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where the bike was last left. Stays on this phone: never in the diagnostics or the log. */
class ParkedBike(context: Context) {
    private val prefs = context.getSharedPreferences("parked", Context.MODE_PRIVATE)
    private val _place = MutableStateFlow(read())
    val place: StateFlow<Seen?> = _place.asStateFlow()

    fun at(seen: Seen) {
        prefs.edit()
            .putLong("time", seen.time)
            .putLong("lat", seen.lat.toRawBits())
            .putLong("lng", seen.lng.toRawBits())
            .apply()
        _place.value = seen
    }

    /** Takes the last point on the bike if a ride was cut off, or no place is known yet, but never an older one than the known place. */
    suspend fun fromRides(dao: RideDao, cutOff: Boolean) {
        if (!cutOff && _place.value != null) return
        val last = dao.lastRiddenPoint() ?: return
        if (last.time > (_place.value?.time ?: 0)) at(Seen(last.time, last.lat, last.lng))
    }

    private fun read(): Seen? {
        if (!prefs.contains("time") || !prefs.contains("lat") || !prefs.contains("lng")) return null
        val lat = Double.fromBits(prefs.getLong("lat", 0L))
        val lng = Double.fromBits(prefs.getLong("lng", 0L))
        if (!lat.isFinite() || !lng.isFinite()) return null
        return Seen(prefs.getLong("time", 0L), lat, lng)
    }
}

package com.yezdiconnect.app.map

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

/**
 * A place to go to. [label] is the rider's word for it: what they typed, or the suggestion they picked. Of what else Google
 * knows about it, only the id may be stored.
 * shortcut: Google can replace an id after a year or so; look one up anew if saved places start to fail.
 */
data class Stop(val placeId: String, val label: String)

/** What the rider saved as [name]: the stops on the way, and the destination last. A place is a trip with one stop. */
data class Trip(val name: String, val stops: List<Stop>)

/** The rider's places and trips. They stay on this phone. */
class SavedTrips(context: Context) {
    private val prefs = context.getSharedPreferences("map", Context.MODE_PRIVATE)
    private val _trips = MutableStateFlow(read())
    val trips: StateFlow<List<Trip>> = _trips.asStateFlow()

    /** Takes the place of what has the same name. */
    fun save(trip: Trip) {
        val same = trips.value.indexOfFirst { it.name.equals(trip.name, ignoreCase = true) }
        store(if (same < 0) trips.value + trip else trips.value.toMutableList().apply { set(same, trip) })
    }

    fun remove(trip: Trip) = store(trips.value - trip)

    private fun store(trips: List<Trip>) {
        val json = JSONArray(
            trips.map { trip ->
                val stops = JSONArray(trip.stops.map { JSONObject().put("id", it.placeId).put("label", it.label) })
                JSONObject().put("name", trip.name).put("stops", stops)
            },
        )
        prefs.edit().putString("saved", json.toString()).apply()
        _trips.value = trips
    }

    private fun read(): List<Trip> = try {
        val json = JSONArray(prefs.getString("saved", "[]"))
        List(json.length()) { i ->
            val trip = json.getJSONObject(i)
            val stops = trip.getJSONArray("stops")
            Trip(trip.getString("name"), List(stops.length()) { stops.getJSONObject(it).run { Stop(getString("id"), getString("label")) } })
        }.filter { it.stops.isNotEmpty() }
    } catch (_: JSONException) {
        emptyList()
    }
}

/** Starts turn-by-turn in Google Maps, for a two-wheeler, to what the rider typed. */
fun googleMapsTo(text: String): Uri = Uri.parse("google.navigation:q=${Uri.encode(text)}&mode=l")

/** The same through [stops] to the last of them. With the ids, Google Maps takes exactly these places. */
fun googleMapsAlong(stops: List<Stop>): Uri {
    val link = Uri.parse("https://www.google.com/maps/dir/").buildUpon().appendQueryParameter("api", "1")
        .appendQueryParameter("destination", stops.last().label).appendQueryParameter("destination_place_id", stops.last().placeId)
    val onTheWay = stops.dropLast(1)
    if (onTheWay.isNotEmpty()) {
        link.appendQueryParameter("waypoints", onTheWay.joinToString("|") { it.label.replace('|', ' ') })
        link.appendQueryParameter("waypoint_place_ids", onTheWay.joinToString("|") { it.placeId })
    }
    return link.appendQueryParameter("travelmode", "two-wheeler").appendQueryParameter("dir_action", "navigate").build()
}

/** Walking directions in Google Maps back to a position (the parked bike). */
fun googleMapsOnFoot(lat: Double, lng: Double): Uri = Uri.parse(
    String.format(Locale.ROOT, "https://www.google.com/maps/dir/?api=1&destination=%.6f,%.6f&travelmode=walking", lat, lng),
)

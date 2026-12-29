package com.yezdiconnect.app.map

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What the rider sees between typing a destination and starting Google Maps. [text] is what they typed. */
sealed interface Plan {
    val text: String

    data class Searching(override val text: String) : Plan
    /** Google Maps may still find the way itself, with [link]. */
    data class Failed(override val text: String, val problem: RouteProblem, val link: Uri) : Plan
    data class Ready(
        override val text: String,
        /** The stops on the way, and the destination last. */
        val stops: List<Stop>,
        /** What Google knows about them, by id. Not for storing. A saved trip has only the rider's own words. */
        val found: Map<String, Place>,
        val otherPlaces: List<Place>,
        val fastest: BikeRoute,
        /** Google's fuel-saving way, or else the shortest. Often it is the fastest one as well. */
        val saver: BikeRoute,
        val saveFuel: Boolean,
        val kmPerLitre: Double?,
        /** Why the last change to the trip didn't work. */
        val problem: RouteProblem? = null,
    ) : Plan {
        val place get() = found[stops.last().placeId]
        val chosen get() = if (saveFuel) saver else fastest

        /** Google knows how much the ways differ, the rider's fuel log how thirsty this bike is. */
        fun litres(route: BikeRoute): Double? {
            val googles = fastest.litres
            if (googles != null && googles > 0 && route.litres != null) {
                val own = kmPerLitre?.let { fastest.meters / 1000.0 / it }
                return route.litres * (own ?: googles) / googles
            }
            // By distance alone, a longer way could not look like the thrifty one.
            return kmPerLitre?.takeIf { saver.meters <= fastest.meters }?.let { route.meters / 1000.0 / it }
        }
    }
}

/** Finds the bike routes to a destination and keeps the rider's choice between fast and thrifty for the next trips. */
class RoutePlanner(
    context: Context,
    private val scope: CoroutineScope,
    private val routes: BikeRoutes,
    private val key: () -> String?,
    private val position: suspend () -> Pair<Double, Double>?,
    private val kmPerLitre: suspend () -> Double?,
) {
    private val prefs = context.getSharedPreferences("map", Context.MODE_PRIVATE)
    private val _plan = MutableStateFlow<Plan?>(null)
    val plan: StateFlow<Plan?> = _plan.asStateFlow()
    private var search: Job? = null

    private val _suggestions = MutableStateFlow<List<Place>>(emptyList())
    /** Places that fit what the rider is typing. */
    val suggestions: StateFlow<List<Place>> = _suggestions.asStateFlow()
    private var typing: Job? = null
    /** A key that Google doesn't suggest places for. */
    private var refused: String? = null

    /** [text] is all that the rider has typed so far. Asks Google once they pause: its free key is good for 100 questions a day. */
    fun typed(text: String) {
        typing?.cancel()
        val start = text.trim()
        val key = key()
        if (start.length < 3 || key == null || key == refused) {
            _suggestions.value = emptyList()
            return
        }
        typing = scope.launch(Dispatchers.Main.immediate) {
            delay(400)
            _suggestions.value = try {
                routes.suggest(key, start, withTimeoutOrNull(1_000) { position() })
            } catch (e: RouteException) {
                // Says nothing while the rider types: Go still works, and shows what is wrong.
                if (e.problem != RouteProblem.Offline && e.problem != RouteProblem.NoAnswer) refused = key
                emptyList()
            }
        }
    }

    fun find(text: String) = search(text, { Plan.Failed(text, it, googleMapsTo(text)) }) { key, from ->
        val places = routes.places(key, text, from)
        Goal(text, listOf(Stop(places.first().id, text)), places.associateBy { it.id }, places.drop(1))
    }

    /** To a suggested [place], which needs no search any more. */
    fun go(place: Place) = Stop(place.id, place.name).let { stop ->
        search(place.name, { Plan.Failed(place.name, it, googleMapsAlong(listOf(stop))) }) { _, _ -> Goal(place.name, listOf(stop), mapOf(place.id to place)) }
    }

    fun start(trip: Trip) = search(trip.name, { Plan.Failed(trip.name, it, googleMapsAlong(trip.stops)) }) { _, _ -> Goal(trip.name, trip.stops) }

    /** The same trip, but to another of the places found. */
    fun goTo(place: Place) = change { now, _, _ ->
        Goal(now.text, now.stops.dropLast(1) + Stop(place.id, now.text), now.found, listOfNotNull(now.place) + now.otherPlaces - place)
    }

    /** Adds what the rider typed as the last stop before the destination. */
    fun addStop(text: String) = change { now, key, from -> now.through(routes.places(key, text, from).first(), text) }

    fun addStop(place: Place) = change { now, _, _ -> now.through(place, place.name) }

    private fun Plan.Ready.through(place: Place, label: String) =
        Goal(text, stops.dropLast(1) + Stop(place.id, label) + stops.last(), found + (place.id to place), otherPlaces)

    fun removeStop(index: Int) = change { now, _, _ -> Goal(now.text, now.stops.filterIndexed { n, _ -> n != index }, now.found, now.otherPlaces) }

    fun prefer(saveFuel: Boolean) {
        prefs.edit().putBoolean("saveFuel", saveFuel).apply()
        _plan.update { if (it is Plan.Ready) it.copy(saveFuel = saveFuel) else it }
    }

    fun close() {
        search?.cancel()
        _plan.value = null
    }

    private class Goal(val text: String, val stops: List<Stop>, val found: Map<String, Place> = emptyMap(), val otherPlaces: List<Place> = emptyList())

    /** A change to the trip. If it fails, the trip stays as it was. */
    private fun change(goal: suspend (Plan.Ready, String, Pair<Double, Double>) -> Goal) {
        val now = plan.value as? Plan.Ready ?: return
        search(now.text, { now.copy(problem = it) }) { key, from -> goal(now, key, from) }
    }

    private fun search(text: String, failed: (RouteProblem) -> Plan, goal: suspend (String, Pair<Double, Double>) -> Goal) {
        search?.cancel()
        typed("")
        _plan.value = Plan.Searching(text)
        // On the main thread, so that the answer to an old search can't slip in after a new one.
        search = scope.launch(Dispatchers.Main.immediate) {
            _plan.value = try {
                val key = key() ?: throw RouteException(RouteProblem.WrongKey)
                val from = position() ?: throw RouteException(RouteProblem.NoPosition)
                val to = goal(key, from)
                val ways = routes.routes(key, from, to.stops.map { it.placeId })
                Plan.Ready(
                    to.text, to.stops, to.found, to.otherPlaces,
                    fastest = ways.minBy { it.seconds },
                    saver = ways.firstOrNull { it.savesFuel } ?: ways.minBy { it.meters },
                    saveFuel = prefs.getBoolean("saveFuel", false),
                    kmPerLitre = kmPerLitre(),
                )
            } catch (e: RouteException) {
                failed(e.problem)
            }
        }
    }
}

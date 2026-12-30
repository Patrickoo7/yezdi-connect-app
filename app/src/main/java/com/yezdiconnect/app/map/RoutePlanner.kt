package com.yezdiconnect.app.map

import android.content.Context
import android.net.Uri
import android.os.SystemClock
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
import kotlin.math.abs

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
        /** All that Google offers. The rider sees two of them. */
        val ways: List<BikeRoute>,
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

/** Places that fit what the rider is typing in the search field or, if [forStop], in the dialog for a stop. */
data class Suggestions(val forStop: Boolean = false, val places: List<Place> = emptyList())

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

    private val _suggestions = MutableStateFlow(Suggestions())
    val suggestions: StateFlow<Suggestions> = _suggestions.asStateFlow()
    private var typing: Job? = null
    /** A key that Google didn't suggest places for, and when. */
    private var refused: Pair<String, Long>? = null

    /** [text] is all that the rider has typed so far. Asks Google once they pause: its free key is good for 100 questions a day. */
    fun typed(text: String, forStop: Boolean = false) {
        typing?.cancel()
        val start = text.trim()
        val key = key().takeIf { start.length >= 3 && !refuses(it) }
        // The last ones stay until there are new ones. Those for the other field don't.
        if (key == null || suggestions.value.forStop != forStop) _suggestions.value = Suggestions(forStop)
        if (key == null) return
        typing = scope.launch(Dispatchers.Main.immediate) {
            delay(400)
            val places = try {
                routes.suggest(key, start, withTimeoutOrNull(1_000) { position() })
            } catch (e: RouteException) {
                // Says nothing while the rider types: Go still works, and shows what is wrong.
                if (e.problem != RouteProblem.Offline && e.problem != RouteProblem.NoAnswer) refused = key to SystemClock.elapsedRealtime()
                emptyList()
            }
            _suggestions.value = Suggestions(forStop, places)
        }
    }

    /** For an hour. By then there may be new free questions, or a service switched on in Google's console. */
    private fun refuses(key: String?) = refused?.let { (which, at) -> which == key && SystemClock.elapsedRealtime() < at + 3_600_000 } == true

    /** A search that works shows that Google answers this key, so suggestions are worth another try. */
    private suspend fun search(key: String, text: String, from: Pair<Double, Double>) = routes.places(key, text, from).also { refused = null }

    fun find(text: String) = search(text, { Plan.Failed(text, it, googleMapsTo(text)) }) { key, from ->
        val places = search(key, text, from)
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
    fun addStop(text: String) = change { now, key, from -> now.through(search(key, text, from).first(), text) }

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

    private suspend fun ways(key: String, from: Pair<Double, Double>, stops: List<Stop>): List<BikeRoute> {
        asked = SystemClock.elapsedRealtime()
        return routes.routes(key, from, stops.map { it.placeId })
    }

    // --- while Google Maps navigates ---
    // shortcut: after the app's process was restarted there is no line, because a destination must not be stored; keep it for the ride if riders miss it.

    private val _line = MutableStateFlow<BikeRoute?>(null)
    /** The way that Google Maps leads, as far as this app can tell. */
    val line: StateFlow<BikeRoute?> = _line.asStateFlow()
    private var goingTo = emptyList<Stop>()
    /** The ways that Google Maps may have taken; empty once its remaining distance has told which one it is. */
    private var candidates = emptyList<BikeRoute>()
    /** Metres to go, according to Google Maps. */
    private var left: Double? = null
    private var asked = 0L
    private var renewal: Job? = null

    /** Google Maps starts to navigate the plan. The chosen way becomes the line on the map. */
    fun ride() {
        val now = plan.value as? Plan.Ready
        close()
        arrived()
        if (now == null) return
        goingTo = now.stops
        // With stops there is only one way, and Google Maps may count to the next stop only.
        // shortcut: a stop that the rider adds in Google Maps itself can cost the line for the same reason; ask how far that stop is if riders miss it.
        candidates = if (now.stops.size == 1) now.ways else emptyList()
        _line.value = now.chosen
    }

    /** Google Maps has [meters] left to go. The first time, that shows which way it has taken. */
    fun remaining(meters: Double) {
        left = meters
        if (candidates.isEmpty()) return
        val way = candidates.fitting(meters)
        candidates = emptyList()
        // The plan may be from another place, or Google Maps may still count for the trip before. The ways from here can fit.
        if (way == null) leftTheLine() else _line.value = way
    }

    /** Null when none is about as long: then Google Maps leads somewhere else, or hasn't found its new way yet. */
    private fun List<BikeRoute>.fitting(meters: Double): BikeRoute? =
        minBy { abs(it.meters - meters) }.takeIf { abs(it.meters - meters) <= maxOf(1_000.0, it.meters * 0.2) }

    /**
     * The rider is on another way than the line. A new line starts where they are, at most once a minute.
     * shortcut: not with stops, because the app doesn't know which ones are done; ask Google for each leg if riders miss it.
     */
    fun leftTheLine() {
        _line.value = null // no line is better than a wrong one
        renewal?.cancel()
        if (goingTo.size != 1) return
        renewal = scope.launch(Dispatchers.Main.immediate) {
            var misfits = 0
            while (_line.value == null) {
                delay(asked + 60_000 - SystemClock.elapsedRealtime())
                try {
                    val key = key() ?: return@launch
                    val ways = ways(key, position() ?: throw RouteException(RouteProblem.NoPosition), goingTo)
                    val meters = left
                    val way = if (meters == null) ways.minBy { it.seconds } else ways.fitting(meters)
                    if (way == null && misfits++ > 0) return@launch arrived()
                    _line.value = way
                } catch (e: RouteException) {
                    if (e.problem != RouteProblem.Offline && e.problem != RouteProblem.NoPosition && e.problem != RouteProblem.NoAnswer) return@launch
                    asked = SystemClock.elapsedRealtime()
                }
            }
        }
    }

    /** Google Maps has ended the navigation, or leads somewhere else. */
    fun arrived() {
        renewal?.cancel()
        goingTo = emptyList()
        candidates = emptyList()
        left = null
        _line.value = null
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
                val ways = ways(key, from, to.stops)
                Plan.Ready(
                    to.text, to.stops, to.found, to.otherPlaces, ways,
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

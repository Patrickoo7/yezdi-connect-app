package com.yezdiconnect.app.map

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the rider sees between typing a destination and starting Google Maps. [text] is what they typed. */
sealed interface Plan {
    val text: String

    data class Searching(override val text: String) : Plan
    data class Failed(override val text: String, val problem: RouteProblem) : Plan
    data class Ready(
        override val text: String,
        val place: Place,
        val otherPlaces: List<Place>,
        val fastest: BikeRoute,
        /** Google's fuel-saving way, or else the shortest. Often it is the fastest one as well. */
        val saver: BikeRoute,
        val saveFuel: Boolean,
        val kmPerLitre: Double?,
    ) : Plan {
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

    fun find(text: String) = search(text) { key, from -> routes.places(key, text, from) }

    /** The same trip, but to another of the places found. */
    fun goTo(place: Place) {
        val now = plan.value as? Plan.Ready ?: return
        search(now.text) { _, _ -> listOf(place) + (listOf(now.place) + now.otherPlaces - place) }
    }

    fun prefer(saveFuel: Boolean) {
        prefs.edit().putBoolean("saveFuel", saveFuel).apply()
        _plan.update { if (it is Plan.Ready) it.copy(saveFuel = saveFuel) else it }
    }

    fun close() {
        search?.cancel()
        _plan.value = null
    }

    private fun search(text: String, places: suspend (String, Pair<Double, Double>) -> List<Place>) {
        search?.cancel()
        _plan.value = Plan.Searching(text)
        // On the main thread, so that the answer to an old search can't slip in after a new one.
        search = scope.launch(Dispatchers.Main.immediate) {
            _plan.value = try {
                val key = key() ?: throw RouteException(RouteProblem.WrongKey)
                val from = position() ?: throw RouteException(RouteProblem.NoPosition)
                val found = places(key, from)
                val ways = routes.routes(key, from, found.first())
                Plan.Ready(
                    text, found.first(), found.drop(1),
                    fastest = ways.minBy { it.seconds },
                    saver = ways.firstOrNull { it.savesFuel } ?: ways.minBy { it.meters },
                    saveFuel = prefs.getBoolean("saveFuel", false),
                    kmPerLitre = kmPerLitre(),
                )
            } catch (e: RouteException) {
                Plan.Failed(text, e.problem)
            }
        }
    }
}

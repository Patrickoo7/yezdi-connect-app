package com.yezdiconnect.app.map

import androidx.annotation.StringRes
import com.yezdiconnect.app.R
import com.yezdiconnect.app.diag.DiagLog
import com.yezdiconnect.app.web.Web
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/** [meters] is how far away it is as the crow flies, when Google says so. */
data class Place(val id: String, val name: String, val address: String, val meters: Int? = null)

/** One way to the destination. [seconds] is with the traffic of this moment, [trafficSeconds] is the part that the traffic costs. */
class BikeRoute(
    val path: List<Pair<Double, Double>>,
    val meters: Int,
    val seconds: Int,
    val trafficSeconds: Int,
    /** What Google expects a two-wheeler to need; null when it doesn't say. */
    val litres: Double?,
    val savesFuel: Boolean,
    /** Google asks for these to be shown with the route. */
    val warnings: List<String>,
)

/** Why there is no bike route, in words the rider can act on. */
enum class RouteProblem(@StringRes val text: Int) {
    WrongKey(R.string.map_problem_key),
    NotEnabled(R.string.route_problem_not_enabled),
    Restricted(R.string.map_problem_restricted),
    NeedsCard(R.string.map_problem_card),
    UsedUp(R.string.route_problem_used_up),
    Offline(R.string.route_problem_offline),
    NoPosition(R.string.route_problem_position),
    UnknownPlace(R.string.route_problem_place),
    NoRoute(R.string.route_problem_no_route),
    NoAnswer(R.string.route_problem_no_answer),
}

class RouteException(val problem: RouteProblem) : Exception()

/** Asks Google for places and for two-wheeler routes to them, never for car routes. */
class BikeRoutes(private val web: Web, private val diag: DiagLog) {

    /** Places that fit [text], the most likely one first. Google prefers those within 50 km of the rider, but finds others too. */
    suspend fun places(key: String, text: String, near: Pair<Double, Double>): List<Place> {
        val question = JSONObject().put("textQuery", text).put("pageSize", 5).put("locationBias", around(near))
        val answer = ask(key, "https://places.googleapis.com/v1/places:searchText", "places.id,places.displayName,places.formattedAddress", question, listOf(text))
        return read {
            answer.optJSONArray("places").objects().map {
                Place(it.getString("id"), it.optJSONObject("displayName")?.optString("text").orEmpty(), it.optString("formattedAddress"))
            }
        }.ifEmpty { throw RouteException(RouteProblem.UnknownPlace) }
    }

    /** Places that fit the beginning [text] of what the rider is typing, the most likely one first. Without [near], Google goes by the internet address. */
    suspend fun suggest(key: String, text: String, near: Pair<Double, Double>?): List<Place> {
        val question = JSONObject().put("input", text)
        if (near != null) question.put("locationBias", around(near)).put("origin", point(near))
        val place = "suggestions.placePrediction"
        val answer = ask(key, "https://places.googleapis.com/v1/places:autocomplete", "$place.placeId,$place.structuredFormat,$place.distanceMeters", question, listOf(text))
        return read {
            answer.optJSONArray("suggestions").objects().mapNotNull { it.optJSONObject("placePrediction") }.map {
                val words = it.getJSONObject("structuredFormat")
                Place(
                    it.getString("placeId"), words.getJSONObject("mainText").getString("text"),
                    words.optJSONObject("secondaryText")?.optString("text").orEmpty(), it.optInt("distanceMeters").takeIf { m -> m > 0 },
                )
            }
        }
    }

    /** The ways to the last of [placeIds], through the others in their order, with live traffic. */
    suspend fun routes(key: String, from: Pair<Double, Double>, placeIds: List<String>): List<BikeRoute> {
        // With stops on the way Google gives neither other ways nor a fuel-saving one, and refuses to be asked for them.
        val direct = placeIds.size == 1
        val question = JSONObject()
            .put("origin", JSONObject().put("location", JSONObject().put("latLng", point(from))))
            .put("destination", JSONObject().put("placeId", placeIds.last()))
            .put("travelMode", "TWO_WHEELER")
            .put("routingPreference", "TRAFFIC_AWARE_OPTIMAL")
        if (direct) question.put("computeAlternativeRoutes", true)
        // Google's default is a coarse line. In bends it is so far off the road that the rider would seem to have left it.
        question.put("polylineQuality", "HIGH_QUALITY").put("polylineEncoding", "GEO_JSON_LINESTRING")
        if (!direct) question.put("intermediates", JSONArray(placeIds.dropLast(1).map { JSONObject().put("placeId", it) }))
        val withFuel = JSONObject(question.toString())
        if (direct) withFuel.put("requestedReferenceRoutes", JSONArray().put("FUEL_EFFICIENT"))
        withFuel.put("extraComputations", JSONArray().put("FUEL_CONSUMPTION"))
        val answer = try {
            ask(key, ROUTES, "$FIELDS,routes.travelAdvisory.fuelConsumptionMicroliters", withFuel, placeIds)
        } catch (e: RouteException) {
            // Google has fuel-saving bike routes in a few countries only. Elsewhere the plain ones are better than none.
            if (e.problem != RouteProblem.NoAnswer) throw e
            ask(key, ROUTES, FIELDS, question, placeIds)
        }
        return read { answer.optJSONArray("routes").objects().map(::route) }.filter { it.path.size > 1 }
            .ifEmpty { throw RouteException(RouteProblem.NoRoute) }
    }

    /** An answer that isn't as expected must not end the app, and a ride with it. */
    private fun <T> read(answer: () -> T): T = try {
        answer()
    } catch (e: JSONException) {
        // "Value Asha's home at mainText of type ...": what Google said can name a place, so only the rest is kept.
        diag.log("ROUTE", "Unexpected answer: ${e.message?.substringAfterLast(" at ")}")
        throw RouteException(RouteProblem.NoAnswer)
    }

    private fun route(json: JSONObject): BikeRoute {
        val seconds = json.getString("duration").seconds()
        val points = json.getJSONObject("polyline").getJSONObject("geoJsonLinestring").getJSONArray("coordinates")
        return BikeRoute(
            // GeoJSON puts the longitude first.
            path = List(points.length()) { points.getJSONArray(it).run { getDouble(1) to getDouble(0) } },
            meters = json.optInt("distanceMeters"),
            seconds = seconds,
            trafficSeconds = (seconds - json.optString("staticDuration", "${seconds}s").seconds()).coerceAtLeast(0),
            litres = json.optJSONObject("travelAdvisory")?.optString("fuelConsumptionMicroliters")?.toDoubleOrNull()?.div(1_000_000),
            savesFuel = "FUEL_EFFICIENT" in json.optJSONArray("routeLabels").strings(),
            warnings = json.optJSONArray("warnings").strings(),
        )
    }

    /** [places] are the ones in the question. Like the key, they stay out of the diagnostics. */
    private suspend fun ask(key: String, url: String, fields: String, question: JSONObject, places: List<String>): JSONObject {
        val answer = try {
            web.ask(url, mapOf("X-Goog-Api-Key" to key, "X-Goog-FieldMask" to fields), question)
        } catch (_: IOException) {
            throw RouteException(RouteProblem.Offline)
        }
        val json = runCatching { JSONObject(answer.body) }.getOrNull()
        if (answer.code == 200 && json != null) return json

        val error = json?.optJSONObject("error")
        // Google's own words, for the diagnostics. They could repeat the question.
        val words = places.fold(error?.optString("message").orEmpty().replace(key, "(key)")) { text, place -> text.replace(place, "(place)") }
        diag.log("ROUTE", "Google: ${answer.code} ${words.take(300)}")
        val reason = error?.optJSONArray("details").objects().firstNotNullOfOrNull { it.optString("reason").ifEmpty { null } }
        throw RouteException(
            when {
                answer.code == 429 -> RouteProblem.UsedUp
                reason == "API_KEY_INVALID" -> RouteProblem.WrongKey
                reason == "SERVICE_DISABLED" || reason == "API_KEY_SERVICE_BLOCKED" || reason == "ACCESS_DENIED" -> RouteProblem.NotEnabled
                reason == "BILLING_DISABLED" -> RouteProblem.NeedsCard
                reason != null && reason.startsWith("API_KEY_") -> RouteProblem.Restricted
                else -> RouteProblem.NoAnswer
            },
        )
    }

    private fun around(p: Pair<Double, Double>) = JSONObject().put("circle", JSONObject().put("center", point(p)).put("radius", 50_000.0))

    private fun point(p: Pair<Double, Double>) = JSONObject().put("latitude", p.first).put("longitude", p.second)

    private fun String.seconds() = removeSuffix("s").toDoubleOrNull()?.toInt() ?: 0

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else List(length()) { optString(it) }

    private companion object {
        const val ROUTES = "https://routes.googleapis.com/directions/v2:computeRoutes"
        const val FIELDS = "routes.routeLabels,routes.distanceMeters,routes.duration,routes.staticDuration,routes.warnings,routes.polyline.geoJsonLinestring"
    }
}

package com.yezdiconnect.app.map

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.diag.DiagLog
import com.yezdiconnect.app.web.Web
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.IOException

private const val KEY = "AIzaSyA0000000000000000000000000000000"

/** The answers in resources/google were written by Google's own client library, and the requests here pass its checks. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class BikeRoutesTest {
    private class Asked(val url: String, val headers: Map<String, String>, val json: JSONObject)

    private val asked = mutableListOf<Asked>()
    private val diag = DiagLog()
    private val me = 18.5204 to 73.8567
    private val wada = listOf("place-1")

    private fun google(name: String) = javaClass.getResource("/google/$name.json")!!.readText()

    private fun error(code: Int, status: String, reason: String? = null) = Web.Answer(
        code,
        """{"error":{"code":$code,"message":"Something about $KEY","status":"$status","details":[${reason?.let { """{"reason":"$it"}""" }.orEmpty()}]}}""",
    )

    /** Gives these answers, one after the other. */
    private fun routes(vararg answers: Web.Answer) = BikeRoutes(
        { url, headers, json ->
            asked += Asked(url, headers, json!!)
            answers[asked.size - 1]
        },
        diag,
    )

    private fun problem(vararg answers: Web.Answer): RouteProblem = runBlocking {
        try {
            routes(*answers).routes(KEY, me, wada)
            fail("no problem")
            throw AssertionError()
        } catch (e: RouteException) {
            e.problem
        }
    }

    @Test fun `asks for bike routes with live traffic, other ways and the one that saves fuel`() = runBlocking {
        routes(Web.Answer(200, google("routes-answer"))).routes(KEY, me, wada)
        val question = asked.single()
        assertEquals("https://routes.googleapis.com/directions/v2:computeRoutes", question.url)
        assertEquals(KEY, question.headers["X-Goog-Api-Key"])
        assertEquals(
            "routes.routeLabels,routes.distanceMeters,routes.duration,routes.staticDuration,routes.warnings," +
                "routes.polyline.geoJsonLinestring,routes.travelAdvisory.fuelConsumptionMicroliters",
            question.headers["X-Goog-FieldMask"],
        )
        val expected = """{"origin":{"location":{"latLng":{"latitude":18.5204,"longitude":73.8567}}},"destination":{"placeId":"place-1"},
            "travelMode":"TWO_WHEELER","routingPreference":"TRAFFIC_AWARE_OPTIMAL","computeAlternativeRoutes":true,
            "polylineQuality":"HIGH_QUALITY","polylineEncoding":"GEO_JSON_LINESTRING","requestedReferenceRoutes":["FUEL_EFFICIENT"],"extraComputations":["FUEL_CONSUMPTION"]}"""
        assertEquals(JSONObject(expected).toString(), question.json.toString())
    }

    @Test fun `with stops on the way, asks for the one best way through them in their order`() = runBlocking {
        routes(Web.Answer(200, google("routes-answer"))).routes(KEY, me, listOf("lonavala", "panchgani", "mahabaleshwar"))
        // Google refuses other ways and a fuel-saving one as soon as there are stops.
        val expected = """{"origin":{"location":{"latLng":{"latitude":18.5204,"longitude":73.8567}}},"destination":{"placeId":"mahabaleshwar"},
            "travelMode":"TWO_WHEELER","routingPreference":"TRAFFIC_AWARE_OPTIMAL","polylineQuality":"HIGH_QUALITY","polylineEncoding":"GEO_JSON_LINESTRING",
            "intermediates":[{"placeId":"lonavala"},{"placeId":"panchgani"}],"extraComputations":["FUEL_CONSUMPTION"]}"""
        assertEquals(JSONObject(expected).toString(), asked.single().json.toString())
    }

    @Test fun `suggestions are asked for near me, and come with their distance`() = runBlocking {
        val places = routes(Web.Answer(200, google("suggestions-answer"))).suggest(KEY, "shani", me)
        val question = asked.single()
        assertEquals("https://places.googleapis.com/v1/places:autocomplete", question.url)
        assertEquals(KEY, question.headers["X-Goog-Api-Key"])
        assertEquals(
            "suggestions.placePrediction.placeId,suggestions.placePrediction.structuredFormat,suggestions.placePrediction.distanceMeters",
            question.headers["X-Goog-FieldMask"],
        )
        val expected = """{"input":"shani","locationBias":{"circle":{"center":{"latitude":18.5204,"longitude":73.8567},"radius":50000.0}},
            "origin":{"latitude":18.5204,"longitude":73.8567}}"""
        assertEquals(JSONObject(expected).toString(), question.json.toString())
        assertEquals(
            listOf(
                Place("place-1", "Shaniwar Wada", "Shaniwar Peth, Pune, Maharashtra, India", 2_400),
                Place("place-2", "Shaniwar Peth", "Pune, Maharashtra, India"),
                Place("place-3", "Shaniwar Wada Road", "", 11_800),
            ),
            places,
        )
    }

    @Test fun `suggestions work without a position, and there may be none`() = runBlocking {
        assertEquals(emptyList<Place>(), routes(Web.Answer(200, "{}")).suggest(KEY, "xyzzy", near = null))
        assertEquals("""{"input":"xyzzy"}""", asked.single().json.toString())
    }

    @Test fun `where I go never gets into the diagnostics, even if Google repeats it`() = runBlocking {
        fun refusal(text: String) = Web.Answer(400, """{"error":{"code":400,"message":"$text"}}""")
        val gone = refusal("No longer valid: id-lonavala, id-home.")
        runCatching { routes(gone, gone).routes(KEY, me, listOf("id-lonavala", "id-home")) }
        asked.clear()
        runCatching { routes(refusal("Nothing found for my street 5.")).places(KEY, "my street 5", me) }
        asked.clear()
        runCatching { routes(refusal("Not for: my stree.")).suggest(KEY, "my stree", me) }
        asked.clear()
        // Not the form that Google describes. Android's own words about that repeat what it found.
        val odd = """{"suggestions":[{"placePrediction":{"placeId":"p","structuredFormat":{"mainText":"Asha's home"}}}]}"""
        runCatching { routes(Web.Answer(200, odd)).suggest(KEY, "ash", me) }
        val log = diag.lines().joinToString("\n")
        assertTrue(log, "No longer valid" in log && "Nothing found" in log && "Not for" in log && "mainText" in log)
        for (secret in listOf("id-lonavala", "id-home", "my stree", "Asha")) assertFalse(log, secret in log)
    }

    @Test fun `reads the answer`() = runBlocking {
        val found = routes(Web.Answer(200, google("routes-answer"))).routes(KEY, me, wada)
        assertEquals(listOf(18_200, 19_900, 15_400), found.map { it.meters })
        assertEquals(listOf(2_520, 2_400, 2_820), found.map { it.seconds })
        assertEquals(listOf(360, 100, 120), found.map { it.trafficSeconds })
        assertEquals(listOf(0.52, 0.56, 0.43), found.map { it.litres })
        assertEquals(listOf(false, false, true), found.map { it.savesFuel })
        assertEquals(listOf(18.5204 to 73.8567, 18.55 to 73.88, 18.58 to 73.9), found[0].path)
        assertEquals("Two-wheeler routes are in beta and might be missing clear paths.", found[0].warnings.single())
    }

    @Test fun `where Google has no fuel-saving bike routes, the plain ones come instead`() = runBlocking {
        val plain = JSONObject(google("routes-answer"))
        for (i in 0..2) plain.getJSONArray("routes").getJSONObject(i).remove("travelAdvisory")
        val found = routes(error(400, "INVALID_ARGUMENT"), Web.Answer(200, plain.toString())).routes(KEY, me, wada)
        assertEquals(3, found.size)
        assertNull(found[0].litres)
        assertEquals("TWO_WHEELER", asked[1].json.getString("travelMode")) // never a car
        assertFalse(asked[1].json.has("requestedReferenceRoutes") || asked[1].json.has("extraComputations"))
        assertFalse(asked[1].headers.getValue("X-Goog-FieldMask").contains("fuel"))
    }

    @Test fun `a refused key is not tried twice, and the reason is clear`() {
        assertEquals(RouteProblem.WrongKey, problem(error(400, "INVALID_ARGUMENT", "API_KEY_INVALID")))
        assertEquals(1, asked.size)
        for ((reason, expected) in listOf(
            "SERVICE_DISABLED" to RouteProblem.NotEnabled, "API_KEY_SERVICE_BLOCKED" to RouteProblem.NotEnabled, "ACCESS_DENIED" to RouteProblem.NotEnabled,
            "BILLING_DISABLED" to RouteProblem.NeedsCard, "API_KEY_ANDROID_APP_BLOCKED" to RouteProblem.Restricted, "API_KEY_HTTP_REFERRER_BLOCKED" to RouteProblem.Restricted,
        )) {
            asked.clear()
            assertEquals(reason, expected, problem(error(403, "PERMISSION_DENIED", reason)))
        }
        asked.clear()
        assertEquals(RouteProblem.UsedUp, problem(error(429, "RESOURCE_EXHAUSTED", "RATE_LIMIT_EXCEEDED")))
    }

    @Test fun `the log says what Google answered, but neither the key nor the destination`() {
        problem(error(403, "PERMISSION_DENIED", "SERVICE_DISABLED"))
        val log = diag.lines().joinToString("\n")
        assertTrue(log, log.contains("403") && log.contains("Something about"))
        assertFalse(log, log.contains(KEY) || log.contains("Shaniwar"))
    }

    @Test fun `no route, an unreadable answer and no internet are told apart`() {
        assertEquals(RouteProblem.NoRoute, problem(Web.Answer(200, "{}")))
        asked.clear()
        assertEquals(RouteProblem.NoAnswer, problem(Web.Answer(502, "<html>"), Web.Answer(502, "<html>")))
        val offline = BikeRoutes({ _, _, _ -> throw IOException("no network") }, diag)
        try {
            runBlocking { offline.routes(KEY, me, wada) }
            fail()
        } catch (e: RouteException) {
            assertEquals(RouteProblem.Offline, e.problem)
        }
    }

    @Test fun `an incomplete answer is a problem, not a crash`() {
        assertEquals(RouteProblem.NoAnswer, problem(Web.Answer(200, """{"routes":[{}]}""")))
        asked.clear()
        // Already there: Google draws no line then.
        assertEquals(RouteProblem.NoRoute, problem(Web.Answer(200, """{"routes":[{"duration":"0s","polyline":{"geoJsonLinestring":{"coordinates":[[73.8,18.5]]}}}]}""")))
        asked.clear()
        try {
            runBlocking { routes(Web.Answer(200, """{"places":[{}]}""")).places(KEY, "a", me) }
            fail()
        } catch (e: RouteException) {
            assertEquals(RouteProblem.NoAnswer, e.problem)
        }
    }

    @Test fun `looks for the place near the rider first`() = runBlocking {
        val places = routes(Web.Answer(200, google("places-answer"))).places(KEY, "shaniwar wada", me)
        assertEquals(listOf(Place("place-1", "Shaniwar Wada", "Shaniwar Peth, Pune, Maharashtra 411030, India"), Place("place-2", "Shaniwar Wada Parking", "Budhwar Peth, Pune, Maharashtra 411002, India")), places)
        val question = asked.single()
        assertEquals("https://places.googleapis.com/v1/places:searchText", question.url)
        assertEquals("places.id,places.displayName,places.formattedAddress", question.headers["X-Goog-FieldMask"])
        assertEquals("shaniwar wada", question.json.getString("textQuery"))
        val circle = question.json.getJSONObject("locationBias").getJSONObject("circle")
        assertEquals(18.5204, circle.getJSONObject("center").getDouble("latitude"), 0.0)
        assertEquals(50_000.0, circle.getDouble("radius"), 0.0)
    }

    @Test fun `an unknown place is said to be one`() {
        try {
            runBlocking { routes(Web.Answer(200, "{}")).places(KEY, "xyzzy", me) }
            fail()
        } catch (e: RouteException) {
            assertEquals(RouteProblem.UnknownPlace, e.problem)
        }
    }
}

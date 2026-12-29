package com.yezdiconnect.app.map

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.diag.DiagLog
import com.yezdiconnect.app.web.Web
import kotlinx.coroutines.CompletableDeferred
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class RoutePlannerTest {
    private val app = ApplicationProvider.getApplicationContext<YezdiApp>()
    private var position: Pair<Double, Double>? = 18.5204 to 73.8567
    private var ownKmPerLitre: Double? = null
    private val destinations = mutableListOf<String>()
    private val searches = mutableListOf<String>()
    private var google: suspend (String) -> Web.Answer = { url -> Web.Answer(200, answer(if ("places" in url) "places-answer" else "routes-answer")) }

    private fun answer(name: String) = javaClass.getResource("/google/$name.json")!!.readText()

    private fun planner() = RoutePlanner(
        app, app.appScope,
        BikeRoutes({ url, _, json ->
            json!!.optString("textQuery").ifEmpty { null }?.let { searches += it }
            json.optJSONObject("destination")?.let {
                val stops = json.optJSONArray("intermediates")
                destinations += (List(stops?.length() ?: 0) { i -> stops!!.getJSONObject(i).getString("placeId") } + it.getString("placeId")).joinToString(" > ")
            }
            google(url)
        }, DiagLog()),
        key = { "key" }, position = { position }, kmPerLitre = { ownKmPerLitre },
    )

    private fun RoutePlanner.settled(): Plan? {
        val end = System.currentTimeMillis() + 5_000
        do {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        } while (plan.value is Plan.Searching && System.currentTimeMillis() < end)
        return plan.value
    }

    private fun RoutePlanner.ready() = settled() as Plan.Ready

    @Test fun `offers the really fastest way and the one that saves fuel`() {
        val plan = planner().apply { find("shaniwar wada") }.ready()
        assertEquals("Shaniwar Wada", plan.place!!.name)
        assertEquals(2_400, plan.fastest.seconds) // Google's own first choice takes 2520 s
        assertEquals(15_400, plan.saver.meters)
        assertSame("the fastest until the rider says otherwise", plan.fastest, plan.chosen)
    }

    @Test fun `the rider's choice holds for the next trip, also after a restart`() {
        planner().apply { find("a"); ready(); prefer(saveFuel = true); assertSame(ready().saver, ready().chosen) }
        val next = planner().apply { find("b") }.ready()
        assertSame(next.saver, next.chosen)
    }

    @Test fun `fuel follows the rider's own economy, and Google's difference between the ways`() {
        ownKmPerLitre = 35.0
        val plan = planner().apply { find("a") }.ready()
        assertEquals(19.9 / 35, plan.litres(plan.fastest)!!, 0.001)
        assertEquals(19.9 / 35 * 430 / 560, plan.litres(plan.saver)!!, 0.001)
        ownKmPerLitre = null
        val googles = planner().apply { find("a") }.ready()
        assertEquals(0.56, googles.litres(googles.fastest)!!, 0.001)
    }

    @Test fun `without Google's fuel figures the shortest way counts as the thrifty one`() {
        google = { url ->
            Web.Answer(200, if ("places" in url) answer("places-answer") else answer("routes-answer").replace("fuelConsumptionMicroliters", "other").replace("FUEL_EFFICIENT", "DEFAULT_ROUTE_ALTERNATE"))
        }
        ownKmPerLitre = 35.0
        val plan = planner().apply { find("a") }.ready()
        assertEquals(15_400, plan.saver.meters)
        assertEquals(15.4 / 35, plan.litres(plan.saver)!!, 0.001)
        ownKmPerLitre = null
        val unknown = planner().apply { find("a") }.ready()
        assertNull(unknown.litres(unknown.saver))
    }

    @Test fun `another place with that name can be taken instead`() {
        val planner = planner().apply { find("shaniwar wada") }
        assertEquals(listOf("Shaniwar Wada Parking"), planner.ready().otherPlaces.map { it.name })
        planner.goTo(planner.ready().otherPlaces.single())
        val plan = planner.ready()
        assertEquals("Shaniwar Wada Parking", plan.place!!.name)
        assertEquals(listOf("Shaniwar Wada"), plan.otherPlaces.map { it.name })
        assertEquals(listOf("place-1", "place-2"), destinations)
    }

    /** Google finds one place for each search, with the search as its id. */
    private fun findsWhatIsSearched() {
        google = { url -> if ("places" in url) Web.Answer(200, """{"places":[{"id":"id-${searches.last()}","displayName":{"text":"Google's ${searches.last()}"}}]}""") else Web.Answer(200, answer("routes-answer")) }
    }

    @Test fun `stops are added before the destination, in the order I add them, and can be removed`() {
        findsWhatIsSearched()
        val planner = planner().apply { find("mahabaleshwar"); ready(); addStop("lonavala"); ready(); addStop("panchgani") }
        assertEquals(listOf("lonavala", "panchgani", "mahabaleshwar"), planner.ready().stops.map { it.label })
        assertEquals("Google's lonavala", planner.ready().found["id-lonavala"]!!.name)
        planner.removeStop(0)
        assertEquals(listOf("panchgani", "mahabaleshwar"), planner.ready().stops.map { it.label })
        assertEquals("mahabaleshwar", planner.ready().text)
        assertEquals(
            listOf("id-mahabaleshwar", "id-lonavala > id-mahabaleshwar", "id-lonavala > id-panchgani > id-mahabaleshwar", "id-panchgani > id-mahabaleshwar"),
            destinations,
        )
    }

    @Test fun `a stop that can't be found leaves the trip as it was`() {
        findsWhatIsSearched()
        val planner = planner().apply { find("mahabaleshwar") }
        val before = planner.ready()
        google = { Web.Answer(200, "{}") }
        planner.addStop("xyzzy")
        assertEquals(before.copy(problem = RouteProblem.UnknownPlace), planner.settled())
    }

    @Test fun `a saved trip starts without searching for its places again`() {
        val trip = Trip("Ghats", listOf(Stop("id-2", "lonavala"), Stop("id-3", "mahabaleshwar")))
        val plan = planner().apply { start(trip) }.ready()
        assertEquals("Ghats", plan.text)
        assertEquals(trip.stops, plan.stops)
        assertTrue(searches.isEmpty())
        assertEquals(listOf("id-2 > id-3"), destinations)
        assertTrue(plan.otherPlaces.isEmpty())
        assertNull(plan.place)
    }

    @Test fun `without routes a saved trip still leads to its places, not to a place with its name`() {
        google = { throw IOException() }
        val trip = Trip("Ghats", listOf(Stop("id-2", "lonavala"), Stop("id-3", "mahabaleshwar")))
        assertEquals(Plan.Failed("Ghats", RouteProblem.Offline, googleMapsAlong(trip.stops)), planner().apply { start(trip) }.settled())
    }

    @Test fun `what can be saved are my words, not Google's`() {
        val planner = planner().apply { find("shaniwar wada") }
        planner.ready()
        planner.goTo(planner.ready().otherPlaces.single())
        assertEquals(listOf(Stop("place-2", "shaniwar wada")), planner.ready().stops)
    }

    @Test fun `an answer that comes after closing changes nothing`() {
        val slow = CompletableDeferred<Unit>()
        val quick = google
        google = { url -> slow.await(); quick(url) }
        val planner = planner().apply { find("a") }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(planner.plan.value is Plan.Searching)
        planner.close()
        slow.complete(Unit)
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        assertNull(planner.plan.value)
    }

    @Test fun `without a position it says so, and keeps the text`() {
        position = null
        assertEquals(Plan.Failed("a", RouteProblem.NoPosition, googleMapsTo("a")), planner().apply { find("a") }.settled())
    }
}

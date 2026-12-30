package com.yezdiconnect.app.map

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.diag.DiagLog
import com.yezdiconnect.app.web.Web
import kotlinx.coroutines.CompletableDeferred
import java.io.IOException
import java.time.Duration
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
    private val origins = mutableListOf<Double>()
    private val searches = mutableListOf<String>()
    private val typed = mutableListOf<String>()
    private var key: String? = "key"
    private var google: suspend (String) -> Web.Answer = { url -> Web.Answer(200, answer(if ("autocomplete" in url) "suggestions-answer" else if ("places" in url) "places-answer" else "routes-answer")) }

    private fun answer(name: String) = javaClass.getResource("/google/$name.json")!!.readText()

    private fun planner() = RoutePlanner(
        app, app.appScope,
        BikeRoutes({ url, _, json ->
            json!!.optString("textQuery").ifEmpty { null }?.let { searches += it }
            json.optString("input").ifEmpty { null }?.let { typed += it }
            json.optJSONObject("origin")?.optJSONObject("location")?.let { origins += it.getJSONObject("latLng").getDouble("latitude") }
            json.optJSONObject("destination")?.let {
                val stops = json.optJSONArray("intermediates")
                destinations += (List(stops?.length() ?: 0) { i -> stops!!.getJSONObject(i).getString("placeId") } + it.getString("placeId")).joinToString(" > ")
            }
            google(url)
        }, DiagLog()),
        key = { key }, position = { position }, kmPerLitre = { ownKmPerLitre },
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

    private fun pause(millis: Long = 400) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    private fun RoutePlanner.names() = suggestions.value.places.map { it.name }

    @Test fun `suggests places once I pause, and asks only for what I've typed by then`() {
        val planner = planner()
        for (text in listOf("s", "sh", "sha", "shan", "shani ")) {
            planner.typed(text)
            pause(100)
        }
        assertTrue("not while I type", typed.isEmpty())
        pause()
        assertEquals(listOf("shani"), typed)
        assertEquals(listOf("Shaniwar Wada", "Shaniwar Peth", "Shaniwar Wada Road"), planner.names())

        planner.typed("shaniw")
        assertEquals("the old ones stay until there are new ones", 3, planner.names().size)
        planner.typed("sh")
        assertEquals(emptyList<String>(), planner.names())
        pause(1_000)
        assertEquals("two letters are too few to ask for", listOf("shani"), typed)
    }

    @Test fun `suggestions that come late don't show up over the routes`() {
        val slow = CompletableDeferred<Unit>()
        val quick = google
        google = { url -> if ("autocomplete" in url) slow.await(); quick(url) }
        val planner = planner().apply { typed("shani"); pause(); find("shani") }
        planner.ready()
        slow.complete(Unit)
        pause()
        assertEquals(emptyList<String>(), planner.names())
    }

    @Test fun `a key that Google refuses for suggestions isn't asked again, another one is`() {
        val quick = google
        google = { url -> if ("autocomplete" in url && key == "key") Web.Answer(403, """{"error":{"code":403,"details":[{"reason":"API_KEY_SERVICE_BLOCKED"}]}}""") else quick(url) }
        val planner = planner().apply { typed("shani"); pause(); typed("shaniw"); pause() }
        assertEquals(listOf("shani"), typed)
        assertNull("no complaint while I type", planner.plan.value)
        assertEquals("Shaniwar Wada", planner.apply { find("shaniwar wada") }.ready().place!!.name)
        key = "another"
        planner.apply { typed("shaniwa"); pause() }
        assertEquals(3, planner.names().size)
    }

    @Test fun `a refusal isn't for ever`() {
        val quick = google
        var refuses = true
        google = { url -> if ("autocomplete" in url && refuses) Web.Answer(429, "{}") else quick(url) }
        val planner = planner().apply { typed("shani"); pause() }
        refuses = false // a new day, or the service was switched on in Google's console
        planner.apply { typed("shaniw"); pause() }
        assertEquals("not yet", 1, typed.size)
        pause(3_600_000)
        planner.apply { typed("shaniwa"); pause() }
        assertEquals(3, planner.names().size)

        refuses = true
        planner.apply { typed("shani"); pause() }
        refuses = false
        planner.apply { find("shaniwar wada"); ready(); typed("shaniw"); pause() }
        assertEquals("a search that works shows that Google answers this key again", 3, planner.names().size)
    }

    @Test fun `the search field and the dialog for a stop don't share their suggestions`() {
        val planner = planner().apply { typed("shani", forStop = true); pause() }
        assertTrue(planner.suggestions.value.forStop)
        planner.typed("shani")
        assertEquals("the other field's places go at once", emptyList<String>(), planner.names())
        pause()
        assertEquals(false to 3, planner.suggestions.value.run { forStop to places.size })
    }

    @Test fun `without internet the next letters try again, without a key nothing is asked`() {
        val quick = google
        google = { throw IOException() }
        val planner = planner().apply { typed("shani"); pause() }
        assertEquals(emptyList<String>(), planner.names())
        google = quick
        planner.apply { typed("shaniw"); pause() }
        assertEquals(3, planner.names().size)
        key = null
        planner.apply { typed("shaniwa"); pause() }
        assertEquals(listOf("shani", "shaniw"), typed)
        assertEquals(emptyList<String>(), planner.names())
    }

    @Test fun `a phone that doesn't know where it is suggests places all the same`() {
        position = null
        assertEquals(3, planner().apply { typed("shani"); pause() }.names().size)
    }

    @Test fun `a suggested place needs no search any more`() {
        val planner = planner().apply { typed("shani"); pause() }
        planner.go(planner.suggestions.value.places.first())
        val plan = planner.ready()
        assertEquals("Shaniwar Wada", plan.text)
        assertEquals("Shaniwar Peth, Pune, Maharashtra, India", plan.place!!.address)
        assertEquals(listOf(Stop("place-1", "Shaniwar Wada")), plan.stops)
        assertEquals(listOf("place-1"), destinations)
        assertTrue(searches.isEmpty() && plan.otherPlaces.isEmpty() && planner.names().isEmpty())

        google = { throw IOException() }
        planner.go(Place("place-3", "Shaniwar Wada Road", ""))
        assertEquals(Plan.Failed("Shaniwar Wada Road", RouteProblem.Offline, googleMapsAlong(listOf(Stop("place-3", "Shaniwar Wada Road")))), planner.settled())
    }

    @Test fun `a suggested stop joins the trip without a search`() {
        val planner = planner().apply { start(Trip("Ghats", listOf(Stop("id-3", "mahabaleshwar")))); ready() }
        planner.addStop(Place("place-1", "Shaniwar Wada", "Pune", 2_400))
        val plan = planner.ready()
        assertEquals(listOf(Stop("place-1", "Shaniwar Wada"), Stop("id-3", "mahabaleshwar")), plan.stops)
        assertEquals("Pune", plan.found["place-1"]!!.address)
        assertTrue(searches.isEmpty())
    }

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

    private fun RoutePlanner.lineKm() = line.value?.let { it.meters / 1000.0 }

    @Test fun `after Start the chosen way is the line on the map`() {
        val planner = planner().apply { find("a"); ready(); prefer(saveFuel = true) }
        assertNull(planner.lineKm())
        planner.ride()
        assertNull("the choice is made", planner.plan.value)
        assertEquals(15.4, planner.lineKm())
        planner.arrived()
        assertNull(planner.lineKm())
    }

    @Test fun `if Google Maps leads another way, its remaining distance shows which`() {
        val planner = planner().apply { find("a"); ready(); ride() }
        assertEquals(19.9, planner.lineKm())
        planner.remaining(18_300.0) // the one that was neither the fastest nor the thrifty one
        assertEquals(18.2, planner.lineKm())
        planner.remaining(15_400.0) // only further on
        assertEquals(18.2, planner.lineKm())
    }

    @Test fun `a navigation that doesn't fit twice is another trip, so its line and its destination are none of ours`() {
        val planner = planner().apply { find("a"); ready(); ride() }
        planner.remaining(4_200.0) // the rider went back without starting, and now goes somewhere else
        assertNull(planner.lineKm())
        pause(300_000)
        assertNull(planner.lineKm())
        planner.leftTheLine()
        pause(300_000)
        assertEquals("the plan, and two more questions", 3, destinations.size)
        // The same when the rider gives Google Maps a new destination on the way.
        planner.apply { find("b"); ready(); ride(); remaining(19_800.0); leftTheLine(); remaining(90_000.0) }
        pause(120_000)
        assertNull(planner.lineKm())
        val asked = destinations.size
        planner.leftTheLine()
        pause(300_000)
        assertEquals(asked, destinations.size)
    }

    @Test fun `a plan from home gets its line, also when I start ten kilometres further along the way`() {
        val here = google
        google = { Web.Answer(200, answer("routes-answer").replace("19900", "29900").replace("18200", "28200").replace("15400", "25400")) }
        val planner = planner().apply { start(Trip("Ghats", listOf(Stop("id-1", "ghats")))); ready() }
        pause(600_000)
        google = here
        planner.ride()
        planner.remaining(19_800.0)
        pause()
        assertEquals(19.9, planner.lineKm())
    }

    @Test fun `after a missed exit the line comes back, also when Google Maps takes longer than the app to find a new way`() {
        val planner = planner().apply { find("a"); ready(); ride(); remaining(19_800.0) }
        pause(600_000)
        planner.remaining(9_000.0)
        planner.leftTheLine()
        pause()
        assertNull("Google Maps still counts along the old way", planner.lineKm())
        planner.remaining(18_300.0)
        pause(60_000)
        assertEquals(18.2, planner.lineKm())
    }

    @Test fun `on a trip with stops, Google Maps may count only to the next one`() {
        val planner = planner().apply { start(Trip("Ghats", listOf(Stop("id-2", "lonavala"), Stop("id-3", "mahabaleshwar")))); ready(); ride() }
        planner.remaining(4_200.0)
        assertEquals(19.9, planner.lineKm())
    }

    @Test fun `who leaves the line gets a new one from where they are, at most once a minute`() {
        val planner = planner().apply { find("a"); ready(); ride(); remaining(19_800.0) }
        planner.leftTheLine()
        assertNull("no line is better than a wrong one", planner.lineKm())
        pause(50_000)
        assertEquals(1, destinations.size)
        position = 18.56 to 73.84
        planner.remaining(15_300.0)
        pause(10_000)
        assertEquals(listOf(18.5204, 18.56), origins)
        assertEquals(listOf("place-1", "place-1"), destinations)
        assertEquals("the one that fits what is left now", 15.4, planner.lineKm())
        pause(300_000)
        assertEquals("nothing more to ask", 2, destinations.size)
        planner.leftTheLine()
        pause()
        assertEquals("the last question is long ago", 3, destinations.size)
    }

    @Test fun `without internet it tries for a new line again and again, until the ride is over`() {
        val quick = google
        val planner = planner().apply { find("a"); ready(); ride() }
        google = { throw IOException() }
        planner.leftTheLine()
        pause(130_000)
        assertEquals(3, destinations.size)
        google = quick
        pause(60_000)
        assertEquals(19.9, planner.lineKm())
        google = { throw IOException() }
        planner.leftTheLine()
        pause(60_000)
        planner.arrived()
        val asked = destinations.size
        pause(300_000)
        assertEquals(asked, destinations.size)
    }

    @Test fun `on a trip with stops nobody knows which ones are done, so the line goes when the rider leaves it`() {
        val planner = planner().apply { start(Trip("Ghats", listOf(Stop("id-2", "lonavala"), Stop("id-3", "mahabaleshwar")))); ready(); ride() }
        assertEquals("the one best way", 19.9, planner.lineKm())
        planner.leftTheLine()
        pause(300_000)
        assertNull(planner.lineKm())
        assertEquals(1, destinations.size)
    }

    @Test fun `a new Start takes the place of the old line, also one without a route`() {
        val planner = planner().apply { find("a"); ready(); ride(); find("b"); ready(); ride() }
        assertEquals(19.9, planner.lineKm())
        google = { throw IOException() }
        planner.apply { find("c"); settled(); ride() }
        assertNull(planner.lineKm())
        assertNull(planner.plan.value)
    }

    @Test fun `without a position it says so, and keeps the text`() {
        position = null
        assertEquals(Plan.Failed("a", RouteProblem.NoPosition, googleMapsTo("a")), planner().apply { find("a") }.settled())
    }
}

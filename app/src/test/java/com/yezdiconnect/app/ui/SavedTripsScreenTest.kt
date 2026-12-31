package com.yezdiconnect.app.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothProfile
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.dash.BikeGatt
import com.yezdiconnect.app.dash.DashState
import com.yezdiconnect.app.dash.Watcher
import com.yezdiconnect.app.map.Plan
import com.yezdiconnect.app.map.Stop
import com.yezdiconnect.app.map.Trip
import com.yezdiconnect.app.rides.Ride
import com.yezdiconnect.app.rides.RidePoint
import com.yezdiconnect.app.rides.Seen
import com.yezdiconnect.app.web.Web
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSettings

private const val KEY = "AIzaSyA0000000000000000000000000000000"

/** My places, trips with stops and rides to follow again, the way a rider uses them. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-port-420dpi")
class SavedTripsScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val searches = mutableListOf<String>()

    /** Google knows every place but "xyzzy", with the search as its id. */
    @Before fun outside() {
        ShadowSettings.setCanDrawOverlays(true)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLastKnownLocation(
            LocationManager.GPS_PROVIDER,
            Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 18.5204; longitude = 73.8567; accuracy = 5f; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            },
        )
        app.web = Web { url, _, json ->
            val text = json!!.optString("textQuery")
            when {
                "places" !in url -> {
                    val answer = JSONObject(javaClass.getResource("/google/routes-answer.json")!!.readText())
                    // With stops on the way, Google only gives one.
                    if (json.has("intermediates")) answer.put("routes", JSONArray().put(answer.getJSONArray("routes")[0]))
                    Web.Answer(200, answer.toString())
                }
                text == "xyzzy" -> Web.Answer(200, "{}")
                else -> {
                    searches += text
                    val name = text.replaceFirstChar(Char::uppercase)
                    Web.Answer(200, """{"places":[{"id":"id-$text","displayName":{"text":"$name"},"formattedAddress":"$name, Maharashtra, India"}]}""")
                }
            }
        }
    }

    private fun open(key: Boolean = true) {
        if (key) app.mapKey.save(KEY)
        compose.setContent { YezdiAppUi(app) }
        compose.waitForIdle()
    }

    private fun go(text: String) {
        compose.onNodeWithText("Where to?").performTextInput(text)
        tap("Go")
        waitFor("Start")
    }

    private fun tap(text: String) = compose.onNodeWithText(text).performClick()

    private fun isThere(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(text: String) = compose.waitUntil(10_000) { isThere(text) }

    private fun addStop(text: String) {
        compose.onNodeWithText("Add a stop").performScrollTo().performClick()
        compose.onNodeWithText("Stop on the way").performTextInput(text)
        tap("Add")
        waitFor("Start")
    }

    private fun sentToGoogleMaps(): String? {
        compose.waitForIdle()
        return shadowOf(compose.activity).nextStartedActivity?.data?.toString()
    }

    private fun webView(v: View = compose.activity.window.decorView): WebView? =
        v as? WebView ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { webView(g.getChildAt(it)) } }

    private fun lastScript(): String? {
        compose.waitForIdle()
        val web = webView()!!
        compose.runOnUiThread { shadowOf(web).webViewClient.onPageFinished(web, "") }
        compose.waitForIdle()
        return shadowOf(web).lastEvaluatedJavascript
    }

    @Test fun `a place is saved under my own name, and one tap finds today's routes to it`() {
        open()
        go("my street 5")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("my street 5") and hasText("Name, such as Home")).performTextInput("Home") // replaces the suggestion
        compose.onAllNodesWithText("Save").onLast().performClick()
        compose.waitForIdle()
        assertEquals("only my own words are stored", listOf(Trip("Home", listOf(Stop("id-my street 5", "my street 5")))), app.savedTrips.trips.value)
        compose.onNodeWithText("Saved as Home").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close").performClick()

        tap("Home")
        waitFor("Start")
        assertEquals("Google isn't asked for the place again", listOf("my street 5"), searches)
        tap("Start")
        assertTrue(sentToGoogleMaps()!!.contains("destination_place_id=id-my%20street%205&"))
        compose.onNodeWithText("Home").assertIsDisplayed()
    }

    @Test fun `stops on the way go to Google Maps in their order, and can be taken out`() {
        open()
        go("mahabaleshwar")
        addStop("lonavala")
        addStop("panchgani")
        compose.onNodeWithText("via lonavala").assertIsDisplayed()
        compose.onNodeWithText("Lonavala, Maharashtra, India", substring = true).assertIsDisplayed()
        compose.waitForIdle()
        compose.onAllNodesWithText("via panchgani").onLast().assertIsDisplayed()
        compose.onNodeWithText("Mahabaleshwar").assertIsDisplayed()
        compose.onAllNodes(isRoot()).onLast().captureRoboImage("build/screenshots/1g-trip.png")
        compose.onNodeWithContentDescription("Remove lonavala").performClick()
        waitFor("Start")
        assertTrue(!isThere("via lonavala"))
        addStop("wai")
        compose.onNodeWithText("Start").performScrollTo().performClick()
        assertTrue(sentToGoogleMaps()!!.contains("destination_place_id=id-mahabaleshwar&waypoints=panchgani%7Cwai&waypoint_place_ids=id-panchgani%7Cid-wai&"))
    }

    @Test fun `a stop that Google doesn't find is said so, and the trip stays`() {
        open()
        go("mahabaleshwar")
        addStop("xyzzy")
        compose.onNodeWithText("Google doesn't find this place. Adding the town may help.").assertIsDisplayed()
        compose.onNodeWithText("Mahabaleshwar").assertIsDisplayed()
    }

    @Test fun `the name of another saved place is only taken with a warning`() {
        app.savedTrips.save(Trip("Home", listOf(Stop("id-1", "a"))))
        open()
        go("work")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        assertTrue(!isThere("Takes the place of"))
        compose.onNode(hasSetTextAction() and hasText("Name, such as Home")).performTextReplacement("home ")
        compose.onNodeWithText("Takes the place of your saved Home.").assertIsDisplayed()
    }

    @Test fun `Google Maps takes nine stops on the way, so there is no tenth`() {
        app.savedTrips.save(Trip("Tour", List(9) { Stop("id-$it", "stop $it") }))
        open()
        tap("Tour")
        waitFor("Start")
        addStop("goa")
        assertEquals(10, (app.routePlanner.plan.value as Plan.Ready).stops.size)
        assertTrue(!isThere("Add a stop"))
    }

    @Test fun `without internet a saved trip still opens in Google Maps at its places`() {
        app.web = Web { _, _, _ -> throw IOException() }
        app.savedTrips.save(Trip("Ghats", listOf(Stop("id-2", "b"), Stop("id-3", "c"))))
        open()
        tap("Ghats")
        waitFor("Open in Google Maps")
        tap("Open in Google Maps")
        assertTrue(sentToGoogleMaps()!!.contains("destination_place_id=id-3&waypoints=b&waypoint_place_ids=id-2&"))
    }

    @Test fun `saved places can be deleted, after a question`() {
        app.savedTrips.save(Trip("Home", listOf(Stop("id-1", "a"))))
        app.savedTrips.save(Trip("Ghats", listOf(Stop("id-2", "b"), Stop("id-3", "c"))))
        open()
        compose.onAllNodes(isRoot()).onLast().captureRoboImage("build/screenshots/1h-places.png")
        tap("Edit")
        compose.onNodeWithContentDescription("Delete Home").performClick()
        compose.onNodeWithText("Delete Home?").assertIsDisplayed()
        tap("Delete")
        compose.waitForIdle()
        assertEquals(listOf("Ghats"), app.savedTrips.trips.value.map { it.name })
    }

    @Test fun `deleting the last saved place closes the dialog, and saving a new one doesn't open it again`() {
        app.savedTrips.save(Trip("Home", listOf(Stop("id-1", "a"))))
        open()
        tap("Edit")
        compose.onNodeWithText("Saved places").assertIsDisplayed()
        compose.onNodeWithContentDescription("Delete Home").performClick()
        tap("Delete")
        compose.waitForIdle()
        assertTrue(app.savedTrips.trips.value.isEmpty())
        assertFalse("empty dialog stays open", isThere("Saved places"))

        go("lonavala")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        compose.onAllNodesWithText("Save").onLast().performClick()
        compose.waitForIdle()
        assertEquals(listOf("lonavala"), app.savedTrips.trips.value.map { it.name })
        assertFalse("dialog came back by itself", isThere("Saved places"))
    }

    @Test fun `a saved place puts the keyboard away, which would cover its routes`() {
        app.savedTrips.save(Trip("Home", listOf(Stop("id-1", "a"))))
        open()
        compose.onNodeWithText("Where to?").performTextInput("lon")
        compose.onNodeWithText("lon").assertIsFocused()
        tap("Home")
        waitFor("Start")
        compose.onNodeWithText("lon").assertIsNotFocused()
    }

    @Test fun `without a map key a saved trip opens in Google Maps at once`() {
        app.savedTrips.save(Trip("Ghats", listOf(Stop("id-2", "b"), Stop("id-3", "c"))))
        open(key = false)
        tap("Ghats")
        assertTrue(sentToGoogleMaps()!!.contains("destination_place_id=id-3&waypoints=b&waypoint_place_ids=id-2&"))
    }

    private fun openOldRide() {
        val dao = app.database.rides()
        runBlocking {
            val id = dao.insert(Ride(startedAt = 1_000, endedAt = 61_000, distanceMeters = 900.0, maxSpeedKmh = 60.0))
            for (i in 0..2) dao.insertPoint(RidePoint(rideId = id, time = 1_000L * i, lat = 18.5 + i, lng = 73.8, speedKmh = 30.0, accuracyMeters = 5f))
        }
        tap("Rides")
        waitFor("max 60 km/h")
        compose.onNodeWithText("max 60 km/h", substring = true).performClick()
        waitFor("Delete ride")
    }

    @Test fun `without a map there is nothing to follow an old ride on`() {
        open(key = false)
        openOldRide()
        assertTrue(!isThere("Ride it again"))
    }

    @Test fun `an old ride can be followed again, also after looking at another tab`() {
        open()
        openOldRide()
        waitFor("Ride it again")
        tap("Ride it again")
        waitFor("Your ride of")
        compose.onNodeWithText("Start ride").assertIsDisplayed()
        val line = "guide([[18.5,73.8],[19.5,73.8],[20.5,73.8]])"
        assertEquals(line, lastScript())
        tap("Setup")
        tap("Map")
        waitFor("Your ride of")
        assertEquals("a new map gets the line again", line, lastScript())
        compose.onNodeWithContentDescription("Close").performClick()
        assertEquals("guide([])", lastScript())
        assertTrue(!isThere("Your ride of"))
    }

    @Test fun `deleting a ride also takes it off the map`() {
        open()
        openOldRide()
        waitFor("Ride it again")
        tap("Ride it again")
        waitFor("Your ride of")
        tap("Rides")
        waitFor("Delete ride")
        tap("Delete ride")
        tap("Delete")
        tap("Map")
        compose.waitForIdle()
        assertTrue(!isThere("Your ride of"))
    }

    @Test
    @Config(sdk = [31], shadows = [BikeGatt::class])
    fun `My bike opens the way on foot`() {
        BikeGatt.reset()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        val adapter = BluetoothAdapter.getDefaultAdapter()
        val bike = adapter.getRemoteDevice("00:11:22:33:44:55").also { shadowOf(it).setName("MY YEZDI") }
        shadowOf(adapter).setBondedDevices(setOf(bike))

        open()
        assertFalse("hidden without a place", isThere("My bike"))
        assertFalse("Edit stays tied to saved places", isThere("Edit"))

        app.parkedBike.at(Seen(1_000, 18.5204, 73.8567))
        compose.waitForIdle()
        compose.onNodeWithText("My bike").assertIsDisplayed()
        assertFalse("Edit stays tied to saved places", isThere("Edit"))

        tap("My bike")
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=18.520400,73.856700&travelmode=walking",
            sentToGoogleMaps(),
        )
        assertNull("walking back doesn't start a ride", shadowOf(compose.activity).nextStartedService)

        app.savedTrips.save(Trip("Home", listOf(Stop("id-1", "a"))))
        compose.waitForIdle()
        compose.onNodeWithText("My bike").assertIsDisplayed()
        compose.onNodeWithText("Home").assertIsDisplayed()
        compose.onNodeWithText("Edit").assertIsDisplayed()
        assertTrue(
            "My bike is the first button in the row of saved places",
            compose.onNodeWithText("My bike").getUnclippedBoundsInRoot().left <
                compose.onNodeWithText("Home").getUnclippedBoundsInRoot().left,
        )

        app.dash.watch(Watcher.BikeTab, true)
        shadowOf(Looper.getMainLooper()).idle()
        val gatt = shadowOf(bike).bluetoothGatts.last()
        BikeGatt.services().forEach(shadowOf(gatt)::addDiscoverableService)
        BikeGatt.onItsOwnThread {
            shadowOf(gatt).gattCallback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
        }
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
        assertEquals(DashState.Connected, app.dash.state.value)
        assertFalse("hidden while the bike is connected", isThere("My bike"))
        compose.onNodeWithText("Home").assertIsDisplayed()
        compose.onNodeWithText("Edit").assertIsDisplayed()

        app.dash.watch(Watcher.BikeTab, false)
        BikeGatt.onItsOwnThread {
            shadowOf(gatt).gattCallback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_DISCONNECTED)
        }
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
        compose.onNodeWithText("My bike").assertIsDisplayed()
    }
}

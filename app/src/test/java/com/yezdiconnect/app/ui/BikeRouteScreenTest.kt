package com.yezdiconnect.app.ui

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.nav.ManeuverParser
import com.yezdiconnect.app.nav.NavigationState
import com.yezdiconnect.app.rides.FillUp
import com.yezdiconnect.app.web.Web
import kotlinx.coroutines.runBlocking
import org.junit.After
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
import java.io.IOException
import java.time.Duration

private const val KEY = "AIzaSyA0000000000000000000000000000000"

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-port-420dpi")
class BikeRouteScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()

    private fun google(url: String) =
        Web.Answer(200, javaClass.getResource("/google/${if ("autocomplete" in url) "suggestions" else if ("places" in url) "places" else "routes"}-answer.json")!!.readText())

    @Before fun outside() {
        ShadowSettings.setCanDrawOverlays(true)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLastKnownLocation(
            LocationManager.GPS_PROVIDER,
            Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 18.5204; longitude = 73.8567; accuracy = 5f; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            },
        )
        app.web = Web { url, _, _ -> google(url) }
    }

    private fun go(text: String) {
        compose.setContent { YezdiAppUi(app) }
        compose.onNodeWithText("Where to?").performTextInput(text)
        compose.onNodeWithText("Go").performClick()
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun shows(vararg texts: String) = texts.forEach { compose.onAllNodesWithText(it, substring = true).onFirst().assertIsDisplayed() }

    private fun webView(v: View = compose.activity.window.decorView): WebView? =
        v as? WebView ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { webView(g.getChildAt(it)) } }

    private fun lastScript(): String? {
        compose.waitForIdle()
        return shadowOf(webView()!!).lastEvaluatedJavascript
    }

    private fun sentToGoogleMaps(): String? {
        compose.waitForIdle()
        val intent = shadowOf(compose.activity).nextStartedActivity ?: return null
        assertEquals("com.google.android.apps.maps", intent.`package`)
        return intent.data.toString()
    }

    @Test fun `Go shows the bike routes, one tap starts Google Maps with exactly that place`() {
        app.mapKey.save(KEY)
        runBlocking { // 35 km per litre
            app.database.rides().insertFillUp(FillUp(time = 1, odometerKm = 1_000.0, litres = 9.0, fullTank = true))
            app.database.rides().insertFillUp(FillUp(time = 2, odometerKm = 1_350.0, litres = 10.0, fullTank = true))
        }
        go("shaniwar wada")
        waitFor("Shaniwar Wada")
        shows("Shaniwar Peth, Pune", "Fastest", "40 min", "19.9 km", "1 min lost in traffic, about 0.57 l", "Saves fuel", "47 min", "15.4 km", "2 min lost in traffic, about 0.44 l", "Two-wheeler routes are in beta")
        assertNull("Google Maps opens only when I say so", sentToGoogleMaps())
        compose.onNodeWithText("Start").performClick()
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=shaniwar%20wada&destination_place_id=place-1&travelmode=two-wheeler&dir_action=navigate",
            sentToGoogleMaps(),
        )
        assertTrue(compose.onAllNodesWithText("Start").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("Start ride").assertIsDisplayed()
    }

    private fun type(field: String, text: String) {
        compose.onNodeWithText(field).performTextInput(text)
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        waitFor("Shaniwar Wada Road")
    }

    private fun gone(text: String) = assertTrue("$text is still there", compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty())

    @Test fun `places show up while I type, one tap shows the bike routes to one of them`() {
        app.mapKey.save(KEY)
        compose.setContent { YezdiAppUi(app) }
        type("Where to?", "shan")
        shows("Shaniwar Wada", "Shaniwar Peth, Pune, Maharashtra, India", "2.4 km", "Shaniwar Peth", "Shaniwar Wada Road", "11.8 km")
        compose.onNode(isRoot()).captureRoboImage("build/screenshots/1i-suggestions.png")
        compose.onNodeWithText("Shaniwar Wada").performClick()
        waitFor("Start")
        gone("Shaniwar Wada Road")
        gone("shan")
        compose.onNodeWithText("Start").performClick()
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=Shaniwar%20Wada&destination_place_id=place-1&travelmode=two-wheeler&dir_action=navigate",
            sentToGoogleMaps(),
        )
    }

    @Test fun `one tap empties the search field`() {
        app.mapKey.save(KEY)
        compose.setContent { YezdiAppUi(app) }
        compose.onNodeWithContentDescription("Clear").assertDoesNotExist()
        type("Where to?", "shan")
        compose.onNodeWithContentDescription("Clear").performClick()
        compose.onNodeWithText("Where to?").assertIsDisplayed()
        gone("Shaniwar Wada Road")
    }

    @Test fun `a stop can be picked from the suggestions too`() {
        app.mapKey.save(KEY)
        go("mahabaleshwar")
        waitFor("Start")
        compose.onNodeWithText("Add a stop").performScrollTo().performClick()
        type("Stop on the way", "shan")
        compose.onNode(isDialog()).captureRoboImage("build/screenshots/1j-suggested-stop.png")
        compose.onNodeWithText("Shaniwar Wada Road").performClick()
        waitFor("via Shaniwar Wada Road")
        // Closed without a stop, the dialog leaves nothing behind.
        compose.onNodeWithText("Add a stop").performScrollTo().performClick()
        type("Stop on the way", "shan")
        compose.onNodeWithText("Cancel").performClick()
        gone("Shaniwar Peth")
        assertTrue(app.routePlanner.suggestions.value.isEmpty())
    }

    @Test fun `the map shows both ways and follows my choice`() {
        app.mapKey.save(KEY)
        go("shaniwar wada")
        waitFor("Shaniwar Wada")
        compose.runOnUiThread { shadowOf(webView()!!).webViewClient.onPageFinished(webView(), "") }
        assertEquals("show([[[18.5204,73.8567],[18.56,73.84],[18.58,73.9]],[[18.5204,73.8567],[18.54,73.89],[18.58,73.9]]],0)", lastScript())
        compose.onNodeWithText("Saves fuel").performClick().assertIsSelected()
        assertEquals("pick(1)", lastScript())
        shows("Prefer fuel-efficient routes")
        compose.onNodeWithContentDescription("Close").performClick()
        assertEquals("hide()", lastScript())
    }

    @Test fun `without a map key Go opens Google Maps at once, as before`() {
        go("shaniwar wada")
        assertEquals("google.navigation:q=shaniwar%20wada&mode=l", sentToGoogleMaps())
    }

    @Test fun `when there is no answer, the reason and Google Maps are one tap away`() {
        app.mapKey.save(KEY)
        app.web = Web { _, _, _ -> throw IOException() }
        go("shaniwar wada")
        val reason = "Bike routes need internet. Google Maps also works without it, in areas you've downloaded (see Setup)."
        waitFor(reason)
        compose.onNodeWithText("Open in Google Maps").performClick()
        assertEquals("google.navigation:q=shaniwar%20wada&mode=l", sentToGoogleMaps())
        assertTrue("the message has done its job", compose.onAllNodesWithText(reason).fetchSemanticsNodes().isEmpty())
    }

    @Test fun `a wrong guess can be changed to another place`() {
        app.mapKey.save(KEY)
        go("shaniwar wada")
        waitFor("Shaniwar Wada")
        compose.onNodeWithText("Not this one?").performClick()
        compose.onNodeWithText("Shaniwar Wada Parking").performClick()
        waitFor("Start")
        compose.onNodeWithText("Start").performClick()
        assertTrue(sentToGoogleMaps()!!.contains("destination_place_id=place-2&"))
    }

    @Test fun `picture of the choice`() {
        app.mapKey.save(KEY)
        go("shaniwar wada")
        waitFor("Shaniwar Wada")
        compose.onNodeWithText("Saves fuel").performClick()
        compose.waitForIdle()
        compose.onNode(isRoot()).captureRoboImage("build/screenshots/1e-routes.png")
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-420dpi")
    fun `picture of the choice with the phone sideways`() {
        app.mapKey.save(KEY)
        go("shaniwar wada")
        waitFor("Shaniwar Wada")
        compose.onNodeWithText("Start").performScrollTo().assertIsDisplayed()
        compose.onNode(isRoot()).captureRoboImage("build/screenshots/1f-routes-sideways.png")
    }

    // --- riding: Google Maps guides in the background, the rider looks at our map ---

    @After fun nobodyNavigates() = NavigationState.update(null)

    private fun googleMapsSays(distance: String, instruction: String, exit: PendingIntent? = null) {
        compose.runOnUiThread { NavigationState.update(ManeuverParser.parse(distance, instruction, null, "21 min · 8.6 km · 9:15 pm ETA"), active = true, exit) }
        compose.waitForIdle()
    }

    private fun pageLoaded() = compose.runOnUiThread { shadowOf(webView()!!).webViewClient.onPageFinished(webView(), "") }

    private fun screenStaysOn(v: View = compose.activity.window.decorView): Boolean =
        v.keepScreenOn || (v as? ViewGroup)?.let { g -> (0 until g.childCount).any { screenStaysOn(g.getChildAt(it)) } } == true

    @Test fun `after Start I ride with our map, and Google Maps tells the next turn`() {
        app.mapKey.save(KEY)
        go("shaniwar wada")
        waitFor("Start")
        pageLoaded()
        compose.waitForIdle()
        assertFalse(screenStaysOn())
        compose.onNodeWithText("Start").performClick()
        sentToGoogleMaps()
        googleMapsSays("350 m", "Turn left onto MG Road")
        shows("350 m", "Left", "MG Road", "21 min · 8.6 km · 9:15 pm ETA", "Start ride")
        compose.onNodeWithText("Go").assertDoesNotExist()
        assertEquals("show([[[18.5204,73.8567],[18.56,73.84],[18.58,73.9]]],0,true)", lastScript())
        assertTrue("nobody can tap a phone on the handlebar all the time", screenStaysOn())
        compose.onNode(isRoot()).captureRoboImage("build/screenshots/1g-riding.png")

        googleMapsSays("Rerouting…", "")
        shows("Looking for a new way…", "End")
        // The page says when the rider has left the line. A new one comes later, from where they are.
        compose.runOnUiThread { shadowOf(webView()!!).webChromeClient!!.onConsoleMessage(ConsoleMessage("Map: left the way", "", 1, ConsoleMessage.MessageLevel.LOG)) }
        assertEquals("hide()", lastScript())

        compose.runOnUiThread { NavigationState.update(null) }
        compose.waitForIdle()
        compose.onNodeWithText("Go").assertIsDisplayed()
        assertFalse(screenStaysOn())
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-420dpi")
    fun `riding with the phone sideways`() {
        compose.setContent { YezdiAppUi(app) }
        googleMapsSays("1.2 km", "At the roundabout, take the 2nd exit onto Jangli Maharaj Road")
        shows("1.2 km", "Roundabout, exit 2", "Jangli Maharaj Road", "End")
        compose.onNode(isRoot()).captureRoboImage("build/screenshots/1h-riding-sideways.png")
    }

    @Test fun `every kind of turn has its symbol and its words`() {
        compose.setContent { YezdiAppUi(app) }
        for ((instruction, words) in listOf(
            "Head south" to "Straight on", "Turn left" to "Left", "Turn right" to "Right", "Slight left" to "Slightly left", "Slight right" to "Slightly right",
            "Sharp left" to "Sharp left", "Sharp right" to "Sharp right", "Keep left" to "Keep left at a fork", "Keep right" to "Keep right at a fork",
            "Make a U-turn" to "U-turn", "At the roundabout, continue" to "Roundabout", "Merge" to "Roads joining", "Arriving at your destination" to "Destination",
        )) {
            googleMapsSays("350 m", instruction)
            compose.onNodeWithText(words).assertIsDisplayed()
        }
        // A turn the app can't read: Google Maps' own words are better than none.
        googleMapsSays("350 m", "Baen mudein")
        shows("Baen mudein")
    }

    @Test fun `End presses Google Maps' own button, or opens Google Maps if there is none`() {
        compose.setContent { YezdiAppUi(app) }
        googleMapsSays("350 m", "Turn left", PendingIntent.getBroadcast(app, 0, Intent("exit"), PendingIntent.FLAG_IMMUTABLE))
        compose.onNodeWithText("End").performClick()
        compose.waitForIdle()
        assertEquals(listOf("exit"), shadowOf(app).broadcastIntents.map { it.action }.filter { it == "exit" })
        assertNull(shadowOf(compose.activity).nextStartedActivity)

        googleMapsSays("350 m", "Turn left")
        compose.onNodeWithText("End").performClick()
        val opened = shadowOf(compose.activity).nextStartedActivity
        assertEquals("com.google.android.apps.maps", opened.`package`)
        assertEquals(Intent.ACTION_MAIN, opened.action)
    }

    @Test fun `the first Start asks whether the app may come back, and keeps the routes meanwhile`() {
        ShadowSettings.setCanDrawOverlays(false)
        app.mapKey.save(KEY)
        go("shaniwar wada")
        waitFor("Start")
        compose.onNodeWithText("Start").performClick()
        shows("Ride with this map?")
        compose.onNode(isDialog()).captureRoboImage("build/screenshots/1k-come-back.png")
        assertNull(sentToGoogleMaps())
        compose.onNodeWithText("Allow").performClick()
        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, shadowOf(compose.activity).nextStartedActivity.action)

        ShadowSettings.setCanDrawOverlays(true)
        compose.onNodeWithText("Start").performClick()
        assertTrue("place-1" in sentToGoogleMaps()!!)
        assertTrue(NavigationState.comeBack())
    }

    @Test fun `who would rather look at Google Maps isn't asked again`() {
        ShadowSettings.setCanDrawOverlays(false)
        app.mapKey.save(KEY)
        go("shaniwar wada")
        waitFor("Start")
        compose.onNodeWithText("Start").performClick()
        compose.onNodeWithText("Not now").performClick()
        assertTrue("place-1" in sentToGoogleMaps()!!)
        compose.onNodeWithText("Go").performClick()
        waitFor("Start")
        compose.onNodeWithText("Start").performClick()
        assertTrue("place-1" in sentToGoogleMaps()!!)
    }

    @Test fun `Setup has the same switch`() {
        ShadowSettings.setCanDrawOverlays(false)
        compose.setContent { YezdiAppUi(app) }
        compose.onNodeWithText("Setup").performClick()
        compose.onNodeWithText("Come back to Yezdi Connect").performScrollTo().assertIsDisplayed()
    }
}

package com.yezdiconnect.app.ui

import android.Manifest
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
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
import com.yezdiconnect.app.rides.FillUp
import com.yezdiconnect.app.web.Web
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException

private const val KEY = "AIzaSyA0000000000000000000000000000000"

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-port-420dpi")
class BikeRouteScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()

    private fun google(url: String) =
        Web.Answer(200, javaClass.getResource(if ("places" in url) "/google/places-answer.json" else "/google/routes-answer.json")!!.readText())

    @Before fun outside() {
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
        compose.onNodeWithText("Start in Google Maps").performClick()
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=shaniwar%20wada&destination_place_id=place-1&travelmode=two-wheeler&dir_action=navigate",
            sentToGoogleMaps(),
        )
        assertTrue(compose.onAllNodesWithText("Start in Google Maps").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("Start ride").assertIsDisplayed()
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
        waitFor("Start in Google Maps")
        compose.onNodeWithText("Start in Google Maps").performClick()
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
        compose.onNodeWithText("Start in Google Maps").performScrollTo().assertIsDisplayed()
        compose.onNode(isRoot()).captureRoboImage("build/screenshots/1f-routes-sideways.png")
    }
}

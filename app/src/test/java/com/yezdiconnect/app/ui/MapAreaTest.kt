package com.yezdiconnect.app.ui

import android.Manifest
import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.MainActivity
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.diag.DiagReport
import com.yezdiconnect.app.rides.Ride
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowWebView

private const val KEY = "AIzaSyA0000000000000000000000000000000"

/** Keeps every JS call and page load, not only the last one. */
@Implements(WebView::class)
class RecordingWebView : ShadowWebView() {
    val calls = mutableListOf<String>()
    var loads = 0

    companion object {
        /** Of all web views together: Google counts each as an opening of the map. */
        var allLoads = 0
    }

    @Implementation override fun evaluateJavascript(script: String, callback: ValueCallback<String>?) {
        calls += script
        super.evaluateJavascript(script, callback)
    }

    @Implementation override fun loadDataWithBaseURL(baseUrl: String?, data: String, mimeType: String?, encoding: String?, historyUrl: String?) {
        loads++
        allLoads++
        super.loadDataWithBaseURL(baseUrl, data, mimeType, encoding, historyUrl)
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31], qualifiers = "w411dp-h891dp-port-420dpi", shadows = [RecordingWebView::class])
class MapAreaTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()

    private fun open() {
        compose.setContent { YezdiAppUi(app) }
        compose.waitForIdle()
    }

    private fun webView(v: View = compose.activity.window.decorView): WebView? =
        v as? WebView ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { webView(g.getChildAt(it)) } }

    private val web: WebView get() {
        compose.waitForIdle()
        return webView()!!
    }
    private val page get() = shadowOf(web).lastLoadDataWithBaseURL.data

    /** What the map's page writes to its console. */
    private fun console(line: String) {
        val client = shadowOf(web).webChromeClient
        compose.runOnUiThread { client.onConsoleMessage(ConsoleMessage(line, "", 1, ConsoleMessage.MessageLevel.ERROR)) }
    }

    private fun shows(text: String) = compose.onNodeWithText(text, substring = true).assertIsDisplayed()

    @Test fun `the map tab leads to the guide, and a pasted key brings the map`() {
        open()
        assertNull(webView())
        compose.onNodeWithText("Set up the map").performClick()
        compose.onNodeWithText("Tap Get a Demo Key", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Your key").performScrollTo().performTextInput(" $KEY ")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        assertTrue(page.contains("js?key=$KEY&"))
        assertTrue(page.contains("const LIVE = true;"))
        assertFalse("nothing left to fill in", Regex("%[A-Z]+%").containsMatchIn(page))
    }

    @Test fun `text that can't be a key gets an explanation instead of an empty map`() {
        open()
        compose.onNodeWithText("Set up the map").performClick()
        compose.onNodeWithText("Your key").performScrollTo().performTextInput("https://console.cloud.google.com")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        shows("That doesn't look like a key")
        assertNull(app.mapKey.value.value)
    }

    @Test fun `Google's reason for refusing the key is shown, and saving the key again tries again`() {
        app.mapKey.save(KEY)
        open()
        // The page's own line comes right behind Google's and must not hide the reason.
        val client = shadowOf(web).webChromeClient
        compose.runOnUiThread {
            for (line in listOf("Google Maps JavaScript API error: BillingNotEnabledMapError\nhttps://x", "Map: key refused")) {
                client.onConsoleMessage(ConsoleMessage(line, "", 1, ConsoleMessage.MessageLevel.ERROR))
            }
        }
        shows("Google wants a payment card for this key")
        assertNull(webView())
        compose.onNodeWithText("Check the key").performClick()
        compose.onNodeWithText("Save").performScrollTo().performClick()
        assertTrue(page.contains(KEY))
    }

    @Test fun `without internet the map can be tried again`() {
        app.mapKey.save(KEY)
        open()
        console("Map: offline")
        shows("The map needs internet")
        compose.onNodeWithText("Try again").performClick()
        assertTrue(page.contains(KEY))
    }

    @Test fun `each point of a ride is sent once, and a new ride starts clean`() {
        app.mapKey.save(KEY)
        runBlocking { app.rideRecorder.start(1_000) }
        open()
        fun ride(second: Long, lat: Double) {
            runBlocking { app.rideRecorder.onLocation(second * 1_000, lat, 73.85, 30.0, 5f) }
            compose.waitForIdle()
        }
        ride(1, 18.52)
        assertNull("the page isn't there yet", shadowOf(web).lastEvaluatedJavascript)
        ride(11, 18.521)
        compose.runOnUiThread { shadowOf(web).webViewClient.onPageFinished(web, "") }
        compose.waitForIdle()
        assertEquals("add([[18.52,73.85],[18.521,73.85]])", shadowOf(web).lastEvaluatedJavascript)
        ride(21, 18.522)
        assertEquals("add([[18.522,73.85]])", shadowOf(web).lastEvaluatedJavascript)
        runBlocking { app.rideRecorder.stop(30_000) }
        compose.waitForIdle()
        assertEquals("clear()", shadowOf(web).lastEvaluatedJavascript)
    }

    @Test fun `when Android closes the map's process, the app and its ride go on with a new map`() {
        app.mapKey.save(KEY)
        open()
        val old = web
        // Not handled, this would close the whole app in the middle of a ride.
        compose.runOnUiThread { assertTrue(shadowOf(old).webViewClient.onRenderProcessGone(old, null)) }
        assertNotSame(old, web)
        assertTrue(shadowOf(old).wasDestroyCalled())
        assertTrue(page.contains(KEY))
    }

    @Test fun `the key can be changed and removed in Setup, and never gets into the diagnostics`() {
        open()
        assertTrue(DiagReport.build(app).contains("Map key:        none"))
        app.mapKey.save(KEY)
        val report = DiagReport.build(app)
        assertTrue(report, report.contains("Map key:        added"))
        assertFalse(report, report.contains(KEY))
        compose.onNodeWithText("Setup").performClick()
        compose.onNodeWithText("Change key").performScrollTo().performClick()
        compose.onNodeWithText("Remove key").performScrollTo().performClick()
        compose.waitForIdle()
        assertNull(app.mapKey.value.value)
    }

    /** Without a key a card is at the bottom of the map's place. It shows where that is: right of [text], over the full height. */
    private fun assertMapBeside(text: String) {
        val card = compose.onNodeWithText(text).getUnclippedBoundsInRoot()
        val map = compose.onNodeWithText("Set up the map").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("the map's place starts at ${map.left}, the cards end at ${card.right}", map.left >= card.right)
        assertTrue("the map's place ends at ${map.bottom}", map.bottom >= 250.dp)
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-420dpi")
    fun `with the phone sideways the map has its own half of the screen`() {
        open()
        assertMapBeside("Start ride")
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-420dpi")
    fun `with the phone sideways a finished ride has room for its map too`() {
        val id = runBlocking { app.database.rides().insert(Ride(startedAt = 1_000, endedAt = 61_000, distanceMeters = 900.0, maxSpeedKmh = 60.0)) }
        compose.setContent { YezdiTheme { RideDetailScreen(app, id, onDeleted = {}, onFollow = {}) } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Delete ride").fetchSemanticsNodes().isNotEmpty() }
        assertMapBeside("Delete ride")
        app.mapKey.save(KEY)
        assertTrue(page.contains("const LIVE = false;"))
    }

    @Test fun `another tab and back is the same map`() {
        app.mapKey.save(KEY)
        open()
        val first = web
        compose.onNodeWithText("Rides").performClick()
        compose.waitForIdle()
        assertNull(webView())
        assertTrue(shadowOf(first).wasOnPauseCalled())
        assertFalse(shadowOf(first).wasDestroyCalled())
        compose.onNodeWithText("Map").performClick()
        assertSame(first, web)
        assertFalse(shadowOf(first).wasDestroyCalled())
        assertEquals(1, (shadowOf(first) as RecordingWebView).loads)
    }

    @Test fun `a short look at another app keeps the map, after 5 minutes it leaves the memory`() {
        app.mapKey.save(KEY)
        open()
        val first = web
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.mainClock.advanceTimeBy(4 * 60_000)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.mainClock.advanceTimeBy(4 * 60_000)
        assertSame("the time in the app doesn't count", first, web)
        assertFalse(shadowOf(first).wasDestroyCalled())

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.mainClock.advanceTimeBy(5 * 60_000 + 100)
        assertTrue(shadowOf(first).wasDestroyCalled())
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertNotSame("back again, it loads anew", first, web)
        assertFalse(shadowOf(web).wasDestroyCalled())
    }

    @Test fun `turned sideways it is still the same map`() {
        app.mapKey.save(KEY)
        var orientation by mutableIntStateOf(Configuration.ORIENTATION_PORTRAIT)
        compose.setContent {
            val config = Configuration(LocalConfiguration.current).apply { this.orientation = orientation }
            CompositionLocalProvider(LocalConfiguration provides config) { YezdiAppUi(app) }
        }
        val first = web
        orientation = Configuration.ORIENTATION_LANDSCAPE
        compose.waitForIdle()
        assertSame(first, web)
        assertFalse(shadowOf(first).wasDestroyCalled())
        assertEquals(1, (shadowOf(first) as RecordingWebView).loads)

        val flags = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0).configChanges
        val needed = ActivityInfo.CONFIG_ORIENTATION or ActivityInfo.CONFIG_SCREEN_SIZE or
            ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or ActivityInfo.CONFIG_SCREEN_LAYOUT
        assertEquals(needed, flags and needed)
    }

    @Test fun `a new ride that began while another tab was open replaces the old line`() {
        app.mapKey.save(KEY)
        runBlocking {
            app.rideRecorder.start(1_000)
            app.rideRecorder.onLocation(1_000, 18.52, 73.85, 30.0, 5f)
            app.rideRecorder.onLocation(11_000, 18.521, 73.85, 30.0, 5f)
        }
        open()
        val first = web
        compose.runOnUiThread { shadowOf(first).webViewClient.onPageFinished(first, "") }
        compose.waitForIdle()
        val calls = (shadowOf(first) as RecordingWebView).calls
        assertEquals(listOf("add([[18.52,73.85],[18.521,73.85]])"), calls)

        compose.onNodeWithText("Rides").performClick()
        compose.waitForIdle()
        calls.clear()

        runBlocking {
            app.rideRecorder.stop(30_000)
            app.rideRecorder.start(40_000)
            app.rideRecorder.onLocation(41_000, 19.01, 72.85, 30.0, 5f)
            app.rideRecorder.onLocation(51_000, 19.011, 72.85, 30.0, 5f)
            app.rideRecorder.onLocation(61_000, 19.012, 72.85, 30.0, 5f)
        }
        compose.onNodeWithText("Map").performClick()
        assertSame(first, web)
        assertEquals(
            listOf("clear()", "add([[19.01,72.85],[19.011,72.85],[19.012,72.85]])"),
            calls,
        )
    }

    @Test fun `once location is allowed the same map asks for the position`() {
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        app.mapKey.save(KEY)
        open()
        val first = web
        compose.runOnUiThread { shadowOf(first).webViewClient.onPageFinished(first, "") }
        compose.waitForIdle()
        assertTrue(page.contains("function locate()"))
        assertNull(shadowOf(first).lastEvaluatedJavascript)

        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertSame(first, web)
        assertEquals(1, (shadowOf(first) as RecordingWebView).loads)
        assertEquals("locate()", shadowOf(first).lastEvaluatedJavascript)
    }

    @Test fun `while a ride is recorded the map looks for no position of its own`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        app.mapKey.save(KEY)
        open()
        val map = web
        val calls = (shadowOf(map) as RecordingWebView).calls
        compose.runOnUiThread { shadowOf(map).webViewClient.onPageFinished(map, "") }
        compose.waitForIdle()
        assertEquals(listOf("locate()"), calls)
        runBlocking { app.rideRecorder.start(1_000) }
        compose.waitForIdle()
        assertEquals(listOf("locate()", "unlocate()"), calls)
        runBlocking { app.rideRecorder.stop(2_000) }
        compose.waitForIdle()
        assertEquals(listOf("locate()", "unlocate()", "locate()"), calls)
    }

    @Test fun `the map of a finished ride goes with its screen`() {
        val ride = Ride(startedAt = 1_000, endedAt = 61_000, distanceMeters = 900.0, maxSpeedKmh = 60.0)
        runBlocking { app.database.rides().insert(ride) }
        app.mapKey.save(KEY)
        open()
        val live = web
        compose.onNodeWithText("Rides").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(formatDateTime(ride.startedAt)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(formatDateTime(ride.startedAt)).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Delete ride").fetchSemanticsNodes().isNotEmpty() }
        val finished = web
        assertNotSame(live, finished)
        assertTrue(shadowOf(finished).lastLoadDataWithBaseURL.data.contains("const LIVE = false;"))

        compose.onNodeWithText("Rides").performClick()
        compose.waitForIdle()
        assertTrue(shadowOf(finished).wasDestroyCalled())
        assertFalse(shadowOf(live).wasDestroyCalled())
    }

    @Test fun `a map that failed behind another tab loads anew`() {
        app.mapKey.save(KEY)
        open()
        val first = web
        fun behindBike(line: String) {
            val client = shadowOf(web).webChromeClient
            compose.onNodeWithText("Bike").performClick()
            compose.waitForIdle()
            compose.runOnUiThread { client.onConsoleMessage(ConsoleMessage(line, "", 1, ConsoleMessage.MessageLevel.ERROR)) }
            compose.onNodeWithText("Map").performClick()
        }
        behindBike("Map: offline")
        assertNotSame("the dead page is shown again", first, web)
        assertTrue(shadowOf(first).wasDestroyCalled())
        assertTrue(page.contains(KEY))
        // Whatever else a page says there is no reason to spend another of Google's free openings.
        val second = web
        behindBike("Google Maps JavaScript API warning: RetiredVersion")
        assertSame(second, web)
    }
}

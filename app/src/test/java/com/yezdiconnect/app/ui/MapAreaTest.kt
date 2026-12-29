package com.yezdiconnect.app.ui

import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.diag.DiagReport
import com.yezdiconnect.app.rides.Ride
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private const val KEY = "AIzaSyA0000000000000000000000000000000"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31], qualifiers = "w411dp-h891dp-port-420dpi")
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
}

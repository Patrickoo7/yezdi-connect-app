package com.yezdiconnect.app.ui

import android.Manifest
import android.view.View
import android.webkit.WebView
import android.view.ViewGroup
import android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.nav.ManeuverParser
import com.yezdiconnect.app.nav.NavigationState
import com.yezdiconnect.app.nav.RideScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31], qualifiers = "w411dp-h891dp-port-420dpi", shadows = [RecordingWebView::class])
class TurnViewTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val left = ManeuverParser.parse("400 m", "Turn left onto MG Road", null, "21 min · 8.6 km · 9:15 pm ETA")!!
    private val brightness get() = compose.activity.window.attributes.screenBrightness

    @After fun nobodyNavigates() = NavigationState.update(null)

    /** The whole view is one button, so its lines are only found one by one in the unmerged tree. */
    private fun text(text: String) = compose.onNodeWithText(text, substring = true, useUnmergedTree = true)

    private fun screen() = compose.onRoot().captureToImage().asAndroidBitmap()

    /** The light of the whole screen in percent of a white one. */
    private fun light() = screen().run {
        val pixels = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
        100 * pixels.sumOf { ColorUtils.calculateLuminance(it) } / pixels.size
    }

    @Test fun `at rest the phone is dim and gives off almost no light`() {
        var screen by mutableStateOf(RideScreen.REST)
        var there by mutableStateOf(true)
        compose.setContent { YezdiTheme { if (there) TurnView(screen, left, "", onTap = {}) } }
        assertEquals(0.1f, brightness, 0f)
        assertTrue("${light()} %", light() < 0.5)
        text("400 m").assertIsDisplayed()
        text("MG Road").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/screenshots/8a-turn-rest.png")

        screen = RideScreen.LATER
        compose.waitForIdle()
        assertEquals("the phone's own brightness again", BRIGHTNESS_OVERRIDE_NONE, brightness, 0f)
        compose.onRoot().captureRoboImage("build/screenshots/8b-turn-later.png")
        screen = RideScreen.NOW
        compose.waitForIdle()
        assertTrue("${light()} %", light() < 8)
        text("21 min · 8.6 km · 9:15 pm ETA").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/screenshots/8c-turn-now.png")

        screen = RideScreen.REST
        compose.waitForIdle()
        assertEquals(0.1f, brightness, 0f)
        there = false
        compose.waitForIdle()
        assertEquals("another tab, or arrived", BRIGHTNESS_OVERRIDE_NONE, brightness, 0f)
    }

    @Test fun `near the turn the edge on its side lights up`() {
        var turn by mutableStateOf(left)
        var screen by mutableStateOf(RideScreen.NOW)
        compose.setContent { YezdiTheme { TurnView(screen, turn, "", onTap = {}) } }
        fun edges() = screen().run { listOf(0, width - 1).map { Color(getPixel(it, height / 3)) == YezdiColors.Accent } }
        assertEquals(listOf(true, false), edges())
        turn = ManeuverParser.parse("400 m", "Make a U-turn")!!
        compose.waitForIdle()
        assertEquals("traffic keeps left", listOf(false, true), edges())
        turn = ManeuverParser.parse("400 m", "Continue straight")!!
        compose.waitForIdle()
        assertEquals(listOf(false, false), edges())
        turn = left; screen = RideScreen.LATER
        compose.waitForIdle()
        assertEquals("still far", listOf(false, false), edges())
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-420dpi")
    fun `sideways everything has room`() {
        compose.setContent { YezdiTheme { TurnView(RideScreen.NOW, left, "", onTap = {}) } }
        for (text in listOf("400 m", "MG Road", "21 min · 8.6 km · 9:15 pm ETA", "Tap for the map")) text(text).assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/screenshots/8d-turn-sideways.png")
    }

    @Test fun `long names and very large letters fit`() {
        val long = ManeuverParser.parse("1.2 km", "At the roundabout, take the 2nd exit onto Jangli Maharaj Road towards Shivajinagar", null, "1 hr 21 min · 38.6 km · 9:15 pm ETA")!!
        var screen by mutableStateOf(RideScreen.NOW)
        compose.setContent { DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) { YezdiTheme { TurnView(screen, long, "", onTap = {}) } } }
        for (text in listOf("1.2 km", "1 hr 21 min · 38.6 km · 9:15 pm ETA", "Tap for the map")) text(text).assertIsDisplayed()
        val lines = listOf("1.2 km", "Jangli Maharaj Road", "1 hr 21 min", "Tap for the map").map { text(it).getUnclippedBoundsInRoot() }
        lines.zipWithNext { a, b -> assertTrue("one above the other: $lines", a.bottom <= b.top) }
        compose.onRoot().captureRoboImage("build/screenshots/8e-turn-large.png")
        screen = RideScreen.REST
        compose.waitForIdle()
        text("1.2 km").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/screenshots/8f-rest-large.png")
    }

    private fun map(v: View = compose.activity.window.decorView): WebView? =
        v as? WebView ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { map(g.getChildAt(it)) } }

    @Test fun `while Google Maps guides there is only the turn, and a tap brings the app with its map for 20 seconds`() {
        app.mapKey.save("AIzaSyA0000000000000000000000000000000")
        compose.setContent { YezdiAppUi(app) }
        compose.waitForIdle()
        val map = map()!!
        compose.runOnUiThread { NavigationState.update(ManeuverParser.parse("2.4 km", "Turn left onto MG Road"), active = true) }
        compose.waitForIdle()
        assertNull("nothing draws the map", map())
        assertTrue("Google Maps is in memory already, so ours leaves it", shadowOf(map).wasDestroyCalled())
        compose.onNodeWithText("Setup").assertDoesNotExist()
        compose.onNodeWithText("2.4 km").assertIsDisplayed().performClick()
        compose.waitForIdle()
        val again = map()!!
        assertNotSame("a new one", map, again)
        assertFalse(shadowOf(again).wasDestroyCalled())
        compose.onNodeWithText("Setup").assertIsDisplayed()
        compose.onNodeWithText("End").assertIsDisplayed()

        compose.mainClock.advanceTimeBy(15_000)
        compose.onNodeWithText("Turn left onto MG Road", substring = true).performClick()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(15_000)
        assertNotNull("another touch keeps it", map())
        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
        assertNull(map())
        assertTrue(shadowOf(again).wasDestroyCalled())

        compose.runOnUiThread { NavigationState.update(null) }
        compose.waitForIdle()
        assertNotNull("arrived", map())
        val views = app.diag.lines().filter { " VIEW" in it }.map { it.substringAfterLast(' ') }.dropWhile { it == "map" }
        assertEquals("what the phone showed is in the diagnostics", listOf("later", "map", "later"), views)
    }

    @Test fun `without the dash the phone tells why it doesn't rest`() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        val turn = ManeuverParser.parse("2.4 km", "Turn left onto MG Road")!!
        NavigationState.update(turn, active = true)
        app.dash.showManeuver(turn)
        compose.setContent { YezdiAppUi(app) }
        compose.mainClock.advanceTimeBy(30_000)
        compose.waitForIdle()
        text("MG Road").assertIsDisplayed()
        text("Tap for the map").assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.banner_dash_no_bike)).assertIsDisplayed()
        compose.onNodeWithText("Setup").assertDoesNotExist()
        app.dash.clear()
    }

    @Test fun `Keep the map keeps it, also for the next ride`() {
        app.mapKey.save("AIzaSyA0000000000000000000000000000000")
        NavigationState.update(ManeuverParser.parse("2.4 km", "Turn left onto MG Road"), active = true)
        compose.setContent { YezdiAppUi(app) }
        compose.onNodeWithText("2.4 km").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Keep the map").performClick()
        val kept = map()
        compose.mainClock.advanceTimeBy(60_000)
        assertSame(kept, map())
        assertFalse(shadowOf(kept!!).wasDestroyCalled())
        assertTrue(app.getSharedPreferences("map", 0).getBoolean("keepMap", false))
        compose.onNodeWithText("Rest between turns").performClick()
        compose.mainClock.advanceTimeBy(21_000)
        compose.waitForIdle()
        assertNull(map())
        assertFalse(app.getSharedPreferences("map", 0).getBoolean("keepMap", true))
    }
}

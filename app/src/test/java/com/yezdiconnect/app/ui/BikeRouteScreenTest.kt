package com.yezdiconnect.app.ui

import android.Manifest
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assertCountEquals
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
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.nav.ManeuverParser
import com.yezdiconnect.app.nav.ManeuverType
import com.yezdiconnect.app.nav.ManeuverType.*
import com.yezdiconnect.app.nav.NavigationState
import com.yezdiconnect.app.nav.PhoneNotificationListener
import com.yezdiconnect.app.rides.FillUp
import com.yezdiconnect.app.rides.RideTrackingService
import com.yezdiconnect.app.web.Web
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowToast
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
        notificationAccess(true)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLastKnownLocation(
            LocationManager.GPS_PROVIDER,
            Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 18.5204; longitude = 73.8567; accuracy = 5f; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            },
        )
        app.web = Web { url, _, _ -> google(url) }
    }

    private fun notificationAccess(on: Boolean) {
        val me = ComponentName(app, PhoneNotificationListener::class.java).flattenToString()
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", if (on) me else "")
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

    private val five = """{"suggestions":[""" + (1..5).joinToString(",") {
        """{"placePrediction":{"placeId":"p$it","structuredFormat":{"mainText":{"text":"Laxmi Place $it"},"secondaryText":{"text":"Sadashiv Peth, Pune, Maharashtra, India"}},"distanceMeters":${it}100}}"""
    } + "]}"

    @Test fun `all five places have room, also while the routes to another one are on the screen`() {
        app.mapKey.save(KEY)
        app.web = Web { url, _, _ -> if ("autocomplete" in url) Web.Answer(200, five) else google(url) }
        go("shaniwar wada")
        waitFor("Start")
        compose.onNodeWithText("shaniwar wada").performTextReplacement("laxmi")
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        waitFor("Laxmi Place 5")
        val heights = (1..5).map { compose.onNodeWithText("Laxmi Place $it").fetchSemanticsNode().boundsInRoot.height }
        assertEquals("the last row is as high as the first: $heights", heights.first(), heights.last(), 1f)
        compose.onNodeWithText("Laxmi Place 5").performClick()
        waitFor("Start")
        assertEquals("Laxmi Place 5", app.routePlanner.plan.value?.text)
    }

    // Above the keyboard with the largest letters, all five places don't fit at once.
    @Test
    @Config(qualifiers = "w411dp-h480dp-port-420dpi")
    fun `the fifth place can be reached above the keyboard with the largest letters`() {
        app.mapKey.save(KEY)
        app.web = Web { url, _, _ -> if ("autocomplete" in url) Web.Answer(200, five) else google(url) }
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                YezdiAppUi(app)
            }
        }
        compose.onNodeWithText("Where to?").performTextInput("laxmi")
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        waitFor("Laxmi Place 5")
        compose.onNodeWithText("Laxmi Place 5").performScrollTo().assertIsDisplayed().performClick()
        waitFor("Start")
        assertEquals("Laxmi Place 5", app.routePlanner.plan.value?.text)
    }

    @Test fun `places I didn't pick go with their field, so that I can start or stop a ride`() {
        app.mapKey.save(KEY)
        var open by mutableStateOf(true)
        compose.setContent { if (open) YezdiAppUi(app) }
        type("Where to?", "shan")
        gone("Start ride")
        // None of them is the right one, so I start in Google Maps by hand.
        googleMapsSays("350 m", "Turn left onto MG Road")
        tapForTheMap()
        shows("Start ride")
        compose.runOnUiThread { NavigationState.update(null) }
        compose.waitForIdle()
        gone("Shaniwar Wada Road")
        // Or I close the app and open it again.
        type("Where to?", "wada")
        open = false
        compose.waitForIdle()
        open = true
        compose.waitForIdle()
        gone("Shaniwar Wada Road")
        shows("Start ride")
    }

    @Test fun `places that come late don't close the dialog in which I type a name`() {
        app.mapKey.save(KEY)
        go("mahabaleshwar")
        waitFor("Start")
        compose.onNodeWithText("mahabaleshwar").performTextReplacement("shan")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        compose.waitForIdle()
        assertTrue(app.routePlanner.suggestions.value.places.isEmpty())
        compose.onNodeWithText("Name, such as Home").assertIsDisplayed()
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
        // What is typed there shows nothing under the search field. Closed without a stop, the dialog leaves nothing behind.
        compose.onNodeWithText("Add a stop").performScrollTo().performClick()
        type("Stop on the way", "shan")
        compose.onAllNodesWithText("Shaniwar Peth").assertCountEquals(1)
        compose.onNodeWithText("Cancel").performClick()
        gone("Shaniwar Peth")
        assertTrue(app.routePlanner.suggestions.value.places.isEmpty())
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

    @After fun nobodyNavigates() {
        NavigationState.update(null)
        NavigationState.comeBack()
    }

    private fun googleMapsSays(distance: String, instruction: String, exit: PendingIntent? = null) {
        compose.runOnUiThread { NavigationState.update(ManeuverParser.parse(distance, instruction, null, "21 min · 8.6 km · 9:15 pm ETA"), active = true, exit, words = distance) }
        compose.waitForIdle()
    }

    /** While Google Maps guides, the phone shows only the next turn until a tap. */
    private fun tapForTheMap() {
        compose.onNodeWithText("Tap for the map", substring = true).performClick()
        compose.waitForIdle()
    }

    private fun pageLoaded() = compose.runOnUiThread { shadowOf(webView()!!).webViewClient.onPageFinished(webView(), "") }

    private fun screenStaysOn(v: View = compose.activity.window.decorView): Boolean =
        v.keepScreenOn || (v as? ViewGroup)?.let { g -> (0 until g.childCount).any { screenStaysOn(g.getChildAt(it)) } } == true

    @Test @Config(shadows = [RecordingWebView::class])
    fun `after Start the app comes back with the next turn, not with a second map`() {
        app.mapKey.save(KEY)
        val loads = RecordingWebView.allLoads
        go("shaniwar wada")
        waitFor("Start")
        val map = webView()!!
        assertEquals("the counter counts", loads + 1, RecordingWebView.allLoads)
        compose.onNodeWithText("Start").performClick()
        sentToGoogleMaps()
        assertFalse("still on the screen", shadowOf(map).wasDestroyCalled())
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertTrue("Google Maps needs the memory now", shadowOf(map).wasDestroyCalled())
        googleMapsSays("2.4 km", "Turn left onto MG Road")
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertEquals("not even for a moment", loads + 1, RecordingWebView.allLoads)
        compose.onNodeWithText("Tap for the map", substring = true).assertIsDisplayed()
        assertNull(webView())
    }

    @Test fun `who keeps the map finds it after Start as it was`() {
        app.getSharedPreferences("map", 0).edit().putBoolean("keepMap", true).commit()
        app.mapKey.save(KEY)
        go("shaniwar wada")
        waitFor("Start")
        val map = webView()!!
        compose.onNodeWithText("Start").performClick()
        sentToGoogleMaps()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        googleMapsSays("2.4 km", "Turn left onto MG Road")
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertSame(map, webView())
        assertFalse(shadowOf(map).wasDestroyCalled())
        shows("Rest between turns")
    }

    @Test fun `after Start and a tap I ride with our map, and Google Maps tells the next turn`() {
        app.mapKey.save(KEY)
        go("shaniwar wada")
        waitFor("Start")
        pageLoaded()
        compose.waitForIdle()
        assertFalse(screenStaysOn())
        compose.onNodeWithText("Start").performClick()
        sentToGoogleMaps()
        googleMapsSays("350 m", "Turn left onto MG Road")
        tapForTheMap()
        pageLoaded()
        compose.waitForIdle()
        shows("350 m", "Turn left onto MG Road", "21 min · 8.6 km · 9:15 pm ETA", "Start ride")
        compose.onNodeWithText("Go").assertDoesNotExist()
        assertEquals("show([[[18.5204,73.8567],[18.56,73.84],[18.58,73.9]]],0,true)", lastScript())
        assertTrue("nobody can tap a phone on the handlebar all the time", screenStaysOn())
        compose.onNode(isRoot()).captureRoboImage("build/screenshots/1g-riding.png")

        googleMapsSays("Rerouting…", "")
        shows("Rerouting…", "End")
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
        tapForTheMap()
        shows("1.2 km", "At the roundabout, take the 2nd exit onto Jangli Maharaj Road", "End")
        compose.onNode(isRoot()).captureRoboImage("build/screenshots/1h-riding-sideways.png")
    }

    @Test fun `every kind of turn has its own symbol, for traffic that keeps left`() = assertEquals(
        listOf(
            STRAIGHT to R.drawable.ic_straight, TURN_LEFT to R.drawable.ic_turn_left, TURN_RIGHT to R.drawable.ic_turn_right,
            SLIGHT_LEFT to R.drawable.ic_turn_slight_left, SLIGHT_RIGHT to R.drawable.ic_turn_slight_right,
            SHARP_LEFT to R.drawable.ic_turn_sharp_left, SHARP_RIGHT to R.drawable.ic_turn_sharp_right,
            KEEP_LEFT to R.drawable.ic_fork_left, KEEP_RIGHT to R.drawable.ic_fork_right,
            U_TURN to R.drawable.ic_u_turn_right, ROUNDABOUT to R.drawable.ic_roundabout_right,
            MERGE to R.drawable.ic_merge, DESTINATION to R.drawable.ic_flag, UNKNOWN to R.drawable.ic_navigation,
        ),
        ManeuverType.entries.map { it to it.symbol },
    )

    @Test fun `the card uses Google Maps' own words, also for a start and for turns the app can't read`() {
        compose.setContent { YezdiAppUi(app) }
        googleMapsSays("", "Head southwest")
        shows("Head southwest")
        googleMapsSays("350 m", "Baen mudein")
        shows("Baen mudein")
    }

    @Test fun `End presses Google Maps' own button, or opens Google Maps if there is none`() {
        compose.setContent { YezdiAppUi(app) }
        googleMapsSays("350 m", "Turn left", PendingIntent.getBroadcast(app, 0, Intent("exit"), PendingIntent.FLAG_IMMUTABLE))
        tapForTheMap()
        compose.onNodeWithText("End").performClick()
        compose.waitForIdle()
        assertEquals(listOf("exit"), shadowOf(app).broadcastIntents.map { it.action }.filter { it == "exit" })
        assertNull(shadowOf(compose.activity).nextStartedActivity)

        googleMapsSays("350 m", "Turn left")
        val maps = ComponentName("com.google.android.apps.maps", "com.google.android.maps.MapsActivity")
        shadowOf(app.packageManager).run {
            addActivityIfNotPresent(maps)
            addIntentFilterForActivity(maps, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        }
        compose.onNodeWithText("End").performClick()
        assertEquals(maps, shadowOf(compose.activity).nextStartedActivity.component)
    }

    @Test fun `the first Start asks whether the app may come back, and keeps the routes meanwhile`() {
        ShadowSettings.setCanDrawOverlays(false)
        app.mapKey.save(KEY)
        go("shaniwar wada")
        waitFor("Start")
        compose.onNodeWithText("Start").performClick()
        shows("Ride with this app?")
        compose.onNode(isDialog()).captureRoboImage("build/screenshots/1k-come-back.png")
        assertNull(sentToGoogleMaps())
        compose.onNodeWithText("Allow").performClick()
        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, shadowOf(compose.activity).nextStartedActivity.action)

        ShadowSettings.setCanDrawOverlays(true)
        compose.onNodeWithText("Start").performClick()
        assertTrue("place-1" in sentToGoogleMaps()!!)
        assertTrue(NavigationState.comeBack())
    }

    @Test fun `when the phone has no appear-on-top settings page a toast says so`() {
        ShadowSettings.setCanDrawOverlays(false)
        app.mapKey.save(KEY)
        val tried = mutableListOf<String?>()
        val noSettings = object : ContextWrapper(compose.activity) {
            override fun startActivity(intent: Intent) {
                tried += intent.action
                throw ActivityNotFoundException()
            }
            override fun startActivity(intent: Intent, options: Bundle?) {
                tried += intent.action
                throw ActivityNotFoundException()
            }
        }
        compose.setContent { CompositionLocalProvider(LocalContext provides noSettings) { YezdiAppUi(app) } }
        compose.onNodeWithText("Where to?").performTextInput("shaniwar wada")
        compose.onNodeWithText("Go").performClick()
        waitFor("Start")
        compose.onNodeWithText("Start").performClick()
        shows("Ride with this app?")
        compose.onNodeWithText("Allow").performClick()
        compose.waitForIdle()
        assertEquals(listOf(Settings.ACTION_MANAGE_OVERLAY_PERMISSION), tried)
        assertEquals("Your phone doesn't have this page. Look for it in its Settings app.", ShadowToast.getTextOfLatestToast())
    }

    @Test fun `without a way on its map the app stays in the background, and doesn't ask to come back`() {
        ShadowSettings.setCanDrawOverlays(false)
        go("shaniwar wada") // no key
        assertTrue("google.navigation" in sentToGoogleMaps().orEmpty())
        assertFalse(NavigationState.comeBack())

        app.mapKey.save(KEY)
        app.web = Web { _, _, _ -> throw IOException() }
        compose.waitForIdle()
        compose.onNodeWithText("Go").performClick()
        waitFor("Open in Google Maps")
        compose.onNodeWithText("Open in Google Maps").performClick()
        assertTrue("google.navigation" in sentToGoogleMaps().orEmpty())
        assertFalse("without network, Google Maps may have a map where this app has none", NavigationState.comeBack())
    }

    @Test fun `a Start while Google Maps already navigates doesn't take its next turn for the first one`() {
        app.mapKey.save(KEY)
        go("shaniwar wada")
        waitFor("Start")
        googleMapsSays("350 m", "Turn left onto MG Road")
        compose.onNodeWithText("Start").performClick()
        assertTrue("place-1" in sentToGoogleMaps().orEmpty())
        assertFalse(NavigationState.comeBack())
    }

    @Test fun `without notification access the app can't notice when to come back, so it doesn't promise it`() {
        ShadowSettings.setCanDrawOverlays(false)
        notificationAccess(false)
        app.mapKey.save(KEY)
        go("shaniwar wada")
        waitFor("Start")
        compose.onNodeWithText("Start").performClick()
        assertTrue("place-1" in sentToGoogleMaps()!!)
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

    @Test fun `Start also records the ride`() {
        app.mapKey.save(KEY)
        go("shaniwar wada")
        waitFor("Start")
        compose.onNodeWithText("Start").performClick()
        assertTrue("place-1" in sentToGoogleMaps()!!)
        val started = shadowOf(app).nextStartedService
        assertEquals(RideTrackingService::class.java.name, started?.component?.className)
        assertTrue(started!!.getBooleanExtra(RideTrackingService.EXTRA_ENDS_BY_ITSELF, false))
    }

    @Test fun `without location allowed or switched on, Start only navigates`() {
        app.mapKey.save(KEY)
        go("shaniwar wada")
        waitFor("Start")
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        compose.onNodeWithText("Start").performClick()
        assertTrue("place-1" in sentToGoogleMaps()!!)
        assertNull(shadowOf(app).nextStartedService)
        assertNull(shadowOf(compose.activity).nextStartedActivity)
        assertNull(ShadowToast.getTextOfLatestToast())

        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        compose.onNodeWithText("Go").performClick()
        waitFor("Start")
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        compose.onNodeWithText("Start").performClick()
        assertTrue("place-1" in sentToGoogleMaps()!!)
        assertNull(shadowOf(app).nextStartedService)
        assertNull(shadowOf(compose.activity).nextStartedActivity)
        assertNull(ShadowToast.getTextOfLatestToast())
    }

    @Test fun `a ride that is recording already goes on`() {
        app.mapKey.save(KEY)
        runBlocking { app.rideRecorder.start(System.currentTimeMillis()) }
        val before = app.rideRecorder.live.value!!.rideId
        go("shaniwar wada")
        waitFor("Start")
        compose.onNodeWithText("Start").performScrollTo().performClick()
        assertTrue("place-1" in sentToGoogleMaps()!!)
        assertNull(shadowOf(app).nextStartedService)
        assertEquals(before, app.rideRecorder.live.value?.rideId)
    }

    @Test fun `with the keyboard open all five places are visible, and the tabs come back`() {
        app.mapKey.save(KEY)
        app.web = Web { url, _, _ -> if ("autocomplete" in url) Web.Answer(200, five) else google(url) }
        val density = app.resources.displayMetrics.density
        fun insets(keyboard: Int) = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (30 * density).toInt(), 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (48 * density).toInt()))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, (keyboard * density).toInt()))
            .setVisible(WindowInsetsCompat.Type.ime(), keyboard > 0).build()
        var keyboard by mutableIntStateOf(320)
        compose.setContent { DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets(keyboard))) { YezdiAppUi(app) } }
        compose.onNodeWithText("Where to?").performTextInput("laxmi")
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        waitFor("Laxmi Place 5")
        gone("Setup")
        for (n in 1..5) {
            val place = compose.onNodeWithText("Laxmi Place $n").fetchSemanticsNode()
            assertEquals("place $n is cut off", place.size.height.toFloat(), place.boundsInRoot.height, 1f)
            assertTrue("place $n is behind the keyboard", place.boundsInRoot.bottom <= (891 - 320) * density)
        }
        keyboard = 0
        compose.waitForIdle()
        compose.onNodeWithText("Setup").assertIsDisplayed()
    }
}

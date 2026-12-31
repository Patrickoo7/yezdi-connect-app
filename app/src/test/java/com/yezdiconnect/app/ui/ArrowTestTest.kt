package com.yezdiconnect.app.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothProfile
import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.dash.BikeGatt
import com.yezdiconnect.app.dash.DashArrows
import com.yezdiconnect.app.nav.ManeuverParser
import com.yezdiconnect.app.nav.ManeuverType.*
import com.yezdiconnect.app.nav.NavigationState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

/** The rider teaches the app the arrows of the dash, at the bike. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31], qualifiers = "w411dp-h891dp-port-420dpi", shadows = [BikeGatt::class])
class ArrowTestTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val adapter = BluetoothAdapter.getDefaultAdapter()
    private val bike = adapter.getRemoteDevice("00:11:22:33:44:55")

    @Before fun paired() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        shadowOf(bike).setName("MY YEZDI")
        shadowOf(adapter).setBondedDevices(setOf(bike))
        BikeGatt.reset()
    }

    @After fun noTurn() = NavigationState.update(null)

    private fun openBikeTab() {
        compose.setContent { YezdiAppUi(app) }
        compose.onNodeWithText("Bike").performClick()
        compose.waitForIdle()
    }

    private fun tap(text: String) {
        compose.onAllNodesWithText(text).onLast().performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun see(text: String) = compose.onNodeWithText(text, substring = true).performScrollTo().assertIsDisplayed()

    private fun isThere(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun bikeAnswers() {
        val gatt = shadowOf(bike).bluetoothGatts.last()
        BikeGatt.services().forEach(shadowOf(gatt)::addDiscoverableService)
        BikeGatt.onItsOwnThread { shadowOf(gatt).gattCallback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED) }
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    /** The arrow number that the dash shows now. */
    private fun onDash() = BikeGatt.written.last { it.startsWith("8210") }.takeLast(2).toInt(16)

    @Test fun `each arrow I see is remembered, and used for the next turns`() {
        openBikeTab()
        see("If an arrow looks wrong")
        tap("Test the arrows")
        see("Switch the ignition on and force-stop the official app.")
        bikeAnswers()
        see("a straight arrow with 1\u00A0m")
        assertEquals(1, onDash())
        tap("Yes, start")
        see("Which arrow does the dash show with 2\u00A0m?")
        compose.onAllNodesWithText("Something else").onLast().performScrollTo()
        compose.onAllNodes(isRoot()).onLast().captureRoboImage("build/screenshots/7-arrow-test.png")
        assertEquals(2, onDash())
        tap("Right")
        assertEquals(3, onDash())
        tap("Something else")
        tap("Sharp right")
        assertEquals("5 is known", 6, onDash())
        tap("Back")
        assertEquals(4, onDash())
        tap("Slightly right")
        tap("No arrow")
        tap("Done")
        val arrows = DashArrows(app)
        assertEquals("sharp right as before", listOf(2, 7, 4, 6), listOf(TURN_RIGHT, SHARP_RIGHT, SLIGHT_RIGHT, UNKNOWN).map(arrows::number))
        assertEquals("the dash is empty again", 6, onDash())
        assertTrue(app.diag.lines().last { "Arrow test" in it }, app.diag.lines().any { "Arrow test: 2 TURN_RIGHT, 3 other, 4 SLIGHT_RIGHT, 6 UNKNOWN" in it })
    }

    @Test fun `it goes through all numbers once and then says that it's done`() {
        openBikeTab()
        tap("Test the arrows")
        bikeAnswers()
        tap("Yes, start")
        val shown = mutableListOf<Int>()
        while (isThere("Which arrow")) {
            shown += onDash()
            tap("Something else")
        }
        assertEquals((2..40) - listOf(5, 13) + 100, shown)
        see("Thank you")
    }

    @Test fun `while Google Maps navigates there is no arrow test`() {
        openBikeTab()
        compose.runOnUiThread { NavigationState.update(ManeuverParser.parse("350 m", "Turn left onto MG Road")) }
        tap("Test the arrows")
        see("Stop the navigation in Google Maps first.")
        bikeAnswers()
        assertEquals(emptyList<String>(), BikeGatt.written.filterNot { it.startsWith("8510") })
    }

    @Test fun `without a paired bike it says what to do`() {
        shadowOf(adapter).setBondedDevices(emptySet())
        openBikeTab()
        see("the phone doesn't find a paired bike")
        assertTrue(!isThere("Test the arrows"))
        tap("Open Bluetooth settings")
        assertEquals(Settings.ACTION_BLUETOOTH_SETTINGS, shadowOf(compose.activity).nextStartedActivity.action)
    }

    @Test fun `the line at the top says whether the dash gets the turns`() {
        openBikeTab()
        assertTrue(!isThere("Turns show on your bike's dash"))
        app.dash.showManeuver(ManeuverParser.parse("350 m", "Turn left onto MG Road")!!)
        compose.waitForIdle()
        compose.onNodeWithText("Looking for your bike's dash…").assertIsDisplayed()
        bikeAnswers()
        compose.onNodeWithText("Turns show on your bike's dash").assertIsDisplayed()
    }

    private fun bannerBackground(text: String): Int {
        val bounds = compose.onNodeWithText(text).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val screen = compose.onRoot().captureToImage().asAndroidBitmap()
        return screen.getPixel(0, bounds.center.y.toInt())
    }

    @Test fun `the line at the top says why the dash shows no turns`() {
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        shadowOf(adapter).setBondedDevices(emptySet())
        compose.setContent { YezdiAppUi(app) }
        compose.waitForIdle()
        assertTrue(!isThere("No turns on the dash"))

        app.dash.showManeuver(ManeuverParser.parse("350 m", "Turn left onto MG Road")!!)
        compose.waitForIdle()
        val noPerm = "No turns on the dash: allow Bluetooth in Setup"
        assertEquals(YezdiColors.WarnBg.toArgb(), bannerBackground(noPerm))

        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        val noBike = "No turns on the dash: Bluetooth is off, or your bike isn't paired"
        assertEquals(YezdiColors.WarnBg.toArgb(), bannerBackground(noBike))

        app.dash.clear()
        compose.waitForIdle()
        assertTrue(!isThere("No turns on the dash"))
    }

    @Test fun `Setup asks for Bluetooth after Location from Android 12 on`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        val asked = mutableListOf<String>()
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                    asked += (input as Array<*>).map { it.toString() }
                    shadowOf(app).grantPermissions(*Permissions.bluetooth)
                    @Suppress("UNCHECKED_CAST")
                    dispatchResult(requestCode, Permissions.bluetooth.associateWith { true } as O)
                }
            }
        }
        compose.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) { YezdiAppUi(app) } }
        compose.onNodeWithText("Setup").performClick()
        compose.waitForIdle()

        val locationTop = compose.onNodeWithText("Location").fetchSemanticsNode().positionInRoot.y
        val bluetoothTop = compose.onNodeWithText("Bluetooth").assertIsDisplayed().fetchSemanticsNode().positionInRoot.y
        val notifTop = compose.onNodeWithText("Notification access").fetchSemanticsNode().positionInRoot.y
        assertTrue("Bluetooth should appear directly after Location", bluetoothTop in (locationTop + 1f)..(notifTop - 1f))
        compose.onNodeWithText("Shows the turns on your bike's dash, and the bike's own numbers in the Bike tab.").assertIsDisplayed()

        compose.onAllNodesWithText("Allowed").assertCountEquals(1)
        compose.onAllNodesWithText("Allow").onFirst().performClick()
        compose.waitForIdle()
        assertEquals(Permissions.bluetooth.toList(), asked)
        compose.onAllNodesWithText("Allowed").assertCountEquals(2)
    }

    @Test
    @Config(sdk = [30])
    fun `before Android 12 Setup doesn't ask for Bluetooth separately`() {
        compose.setContent { YezdiAppUi(app) }
        compose.onNodeWithText("Setup").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Location").assertIsDisplayed()
        compose.onNodeWithText("Bluetooth").assertDoesNotExist()
        compose.onNodeWithText("Shows the turns on your bike's dash", substring = true).assertDoesNotExist()
    }

    @Test fun `when the phone has no Bluetooth settings page a toast says so`() {
        shadowOf(adapter).setBondedDevices(emptySet())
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
        compose.onNodeWithText("Bike").performClick()
        compose.waitForIdle()
        tap("Open Bluetooth settings")
        assertEquals(listOf(Settings.ACTION_BLUETOOTH_SETTINGS), tried)
        assertEquals("Your phone doesn't have this page. Look for it in its Settings app.", ShadowToast.getTextOfLatestToast())
    }
}

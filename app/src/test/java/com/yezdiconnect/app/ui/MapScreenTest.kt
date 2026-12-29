package com.yezdiconnect.app.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.app.ActivityOptionsCompat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import android.location.LocationManager
import android.provider.Settings
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.rides.RideTrackingService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-port-420dpi")
class MapScreenTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()

    @Before fun permitted() =
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun startRide(locationOn: Boolean) {
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(locationOn)
        compose.setContent { YezdiAppUi(app) }
        compose.onNodeWithText("Start ride").performClick()
        compose.waitForIdle()
    }

    private fun sentAfterStopThenStart(millis: Long): Intent? {
        runBlocking { app.rideRecorder.start(System.currentTimeMillis() - 60_000) }
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
        compose.setContent { YezdiAppUi(app) }
        compose.onNodeWithText("Stop ride").performClick()
        compose.waitForIdle()
        shadowOf(app).clearNextStartedActivities()
        while (shadowOf(app).nextStartedService != null) Unit
        runBlocking { app.rideRecorder.stop(System.currentTimeMillis()) } // the service isn't running here
        compose.waitForIdle()
        ShadowSystemClock.advanceBy(Duration.ofMillis(millis))
        compose.onNodeWithText("Start ride").performClick()
        compose.waitForIdle()
        return shadowOf(app).nextStartedService
    }

    @Test fun `the second tap of a double tap on Stop ride starts nothing`() = assertNull(sentAfterStopThenStart(200))

    @Test fun `Start ride works again a moment after Stop ride`() = assertNotNull(sentAfterStopThenStart(1_500)).let {}

    private fun sentByStopAfterStart(millis: Long): Intent? {
        compose.setContent { YezdiAppUi(app) }
        runBlocking { app.rideRecorder.start(System.currentTimeMillis() - millis) } // the service isn't running here
        compose.waitForIdle()
        compose.onNodeWithText("Stop ride").performClick()
        compose.waitForIdle()
        return shadowOf(app).nextStartedService
    }

    @Test fun `the second tap of a double tap on Start ride stops nothing`() = assertNull(sentByStopAfterStart(200))

    @Test fun `Stop ride works a moment after Start ride`() = assertNotNull(sentByStopAfterStart(1_500)).let {}

    @Test fun `Stop ride works after the phone set its clock back`() = assertNotNull(sentByStopAfterStart(-300_000)).let {}

    @Test fun `allowing location goes on to start the ride`() {
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
        // Android's permission dialog, answered with "allow".
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                permitted()
                dispatchResult(requestCode, Activity.RESULT_OK, Intent())
            }
        }
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        compose.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) { YezdiAppUi(app) } }
        compose.onNodeWithText("Start ride").performClick()
        compose.waitForIdle()
        assertEquals(RideTrackingService::class.java.name, shadowOf(app).nextStartedService?.component?.className)
    }

    @Test fun `with location switched off no ride starts and the setting opens`() {
        startRide(locationOn = false)
        assertNull(shadowOf(app).nextStartedService)
        assertEquals(
            "Location is switched off on this phone. Switch it on, then tap Start ride again.",
            ShadowToast.getTextOfLatestToast(),
        )
        assertEquals(Settings.ACTION_LOCATION_SOURCE_SETTINGS, shadowOf(app).nextStartedActivity.action)
    }

    @Test fun `with location on the ride starts`() {
        startRide(locationOn = true)
        assertEquals(RideTrackingService::class.java.name, shadowOf(app).nextStartedService.component?.className)
        assertNull(shadowOf(app).nextStartedActivity)
    }
}

package com.yezdiconnect.app.ui

import android.Manifest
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

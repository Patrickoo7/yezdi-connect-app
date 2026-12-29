package com.yezdiconnect.app.rides

import android.content.Intent
import android.location.Location
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationResult
import com.yezdiconnect.app.YezdiApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class RideTrackingServiceTest {
    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val service = Robolectric.buildService(RideTrackingService::class.java).create().get()
    private val start get() = Intent(app, RideTrackingService::class.java)
    private val stop get() = start.setAction("com.yezdiconnect.app.STOP_RIDE")
    private val live get() = app.rideRecorder.live.value

    /** The database works on its own threads and comes back to the main one. */
    private fun settle(until: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!until() && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertTrue(until())
    }

    private fun fix() {
        val callback = RideTrackingService::class.java.getDeclaredField("callback")
            .apply { isAccessible = true }.get(service) as LocationCallback
        val location = Location("gps").apply { latitude = 18.52; longitude = 73.85; time = 1L; accuracy = 5f }
        callback.onLocationResult(LocationResult.create(listOf(location)))
    }

    @Test fun `a normal stop ends the service and says why nothing was kept`() {
        service.onStartCommand(start, 0, 1)
        settle { live != null }
        service.onStartCommand(stop, 0, 2)
        settle { shadowOf(service).isStoppedBySelf }
        assertEquals(2, shadowOf(service).stopSelfId)
        assertEquals("Ride not saved: GPS recorded less than 100 m.", ShadowToast.getTextOfLatestToast())
    }

    @Test fun `a ride started while the last one is still being saved keeps its GPS`() {
        service.onStartCommand(start, 0, 1)
        settle { live != null }
        val first = live!!.rideId
        service.onStartCommand(stop, 0, 2)
        service.onStartCommand(start, 0, 3)
        settle { live != null && live!!.rideId != first && ShadowToast.getLatestToast() != null }
        // Android only ends the service if no start came after the one named here.
        assertEquals(2, shadowOf(service).stopSelfId)
        fix()
        settle { live!!.path.size == 1 }
    }
}

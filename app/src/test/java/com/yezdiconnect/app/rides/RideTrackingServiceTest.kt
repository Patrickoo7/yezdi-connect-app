package com.yezdiconnect.app.rides

import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class RideTrackingServiceTest {
    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val controller = Robolectric.buildService(RideTrackingService::class.java).create()
    private val service = controller.get()
    private val gps get() = shadowOf(app.getSystemService(LocationManager::class.java))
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

    /** What the phone's GPS reports [millis] after its first fix. */
    private fun fix(millis: Long = 0, speedKmh: Int = 0) = gps.simulateLocation(
        Location(LocationManager.GPS_PROVIDER).apply {
            latitude = 18.52; longitude = 73.85; time = 1 + millis; accuracy = 5f; speed = speedKmh / 3.6f
        },
    )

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

    @Test fun `every GPS fix shows its speed at once`() {
        service.onStartCommand(start, 0, 1)
        settle { live != null }
        // About one a second, some a little early. None may be held back.
        listOf(4, 5, 3, 0).forEachIndexed { i, kmh ->
            fix(i * 900L, kmh)
            settle { live!!.speedKmh?.roundToInt() == kmh }
        }
    }

    @Test fun `GPS is switched off when the ride ends`() {
        service.onStartCommand(start, 0, 1)
        settle { live != null }
        assertEquals(1, gps.getLocationUpdateListeners(LocationManager.GPS_PROVIDER).size)
        controller.destroy()
        assertEquals(0, gps.getLocationUpdateListeners(LocationManager.GPS_PROVIDER).size)
    }
}

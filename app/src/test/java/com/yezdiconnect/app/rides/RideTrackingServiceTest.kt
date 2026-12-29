package com.yezdiconnect.app.rides

import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.dash.BikeLive
import com.yezdiconnect.app.dash.DashState
import com.yezdiconnect.app.protocol.BikeUuids
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.time.Duration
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

    @Test fun `during a ride the app stays with the bike, and notes its numbers next to those of GPS`() {
        assertEquals(DashState.Off, app.dash.state.value)
        service.onStartCommand(start, 0, 1)
        settle { live != null }
        assertEquals("it would connect, if there were a paired bike", DashState.NoBike, app.dash.state.value)
        app.dash.showSample(BikeLive().with(BikeUuids.SPEED, listOf(41, 0), whole = false, now = 0))
        for (second in 0..11) {
            fix(1_800_000_000_000 + second * 1_000, 40)
            settle { app.rideRecorder.gpsPace.fixes == second + 1 }
        }
        val notes = app.diag.lines().filter { " BIKE" in it }
        assertEquals("every 5 seconds: $notes", 3, notes.size)
        assertTrue(notes[0], "GPS 40 km/h, 0.00 km. Bike 41 km/h, - rpm" in notes[0])
        gps.simulateLocation(Location(LocationManager.GPS_PROVIDER).apply { latitude = 18.52; longitude = 73.85; time = 1_800_000_020_000; accuracy = 5f })
        settle { app.rideRecorder.gpsPace.fixes == 13 }
        assertTrue("no speed is not 0 km/h", "GPS - km/h" in app.diag.lines().last { " BIKE" in it })
        controller.destroy()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        assertEquals(DashState.Off, app.dash.state.value)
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

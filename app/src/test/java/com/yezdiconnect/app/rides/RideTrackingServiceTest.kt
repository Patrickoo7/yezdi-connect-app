package com.yezdiconnect.app.rides

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothProfile
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.dash.BikeGatt
import com.yezdiconnect.app.dash.BikeLive
import com.yezdiconnect.app.dash.DashState
import com.yezdiconnect.app.nav.ManeuverParser
import com.yezdiconnect.app.nav.NavigationState
import com.yezdiconnect.app.protocol.BikeUuids
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.time.Duration
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31], shadows = [BikeGatt::class])
class RideTrackingServiceTest {
    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val controller = Robolectric.buildService(RideTrackingService::class.java).create()
    private val service = controller.get()
    private val gps get() = shadowOf(app.getSystemService(LocationManager::class.java))
    private val start get() = Intent(app, RideTrackingService::class.java)
    private val autoStart get() = start.putExtra(RideTrackingService.EXTRA_ENDS_BY_ITSELF, true)
    private val stop get() = start.setAction("com.yezdiconnect.app.STOP_RIDE")
    private val live get() = app.rideRecorder.live.value

    @Before fun resetBike() {
        BikeGatt.reset()
    }

    @After fun cleanUp() {
        NavigationState.update(null)
    }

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

    private fun fixAt(timeMs: Long, speedKmh: Int = 30, lat: Double = 18.52, lng: Double = 73.85) = gps.simulateLocation(
        Location(LocationManager.GPS_PROVIDER).apply {
            latitude = lat; longitude = lng; time = timeMs; accuracy = 5f; speed = speedKmh / 3.6f
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() // an app that asks once a minute gets none sooner
        },
    )

    private val gpsEvery get() = gps.getLocationRequests(LocationManager.GPS_PROVIDER).single().intervalMillis

    @Test fun `off the bike for 5 minutes GPS looks once a minute, and riding brings it back`() {
        service.onStartCommand(start, 0, 1)
        settle { live != null }
        fixAt(System.currentTimeMillis() - 6 * 60_000L, speedKmh = 30)
        settle { app.rideRecorder.gpsPace.fixes == 1 }
        assertEquals(0, gpsEvery)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))
        assertEquals(60_000, gpsEvery)
        fixAt(System.currentTimeMillis(), speedKmh = 5, lat = 18.5210)
        settle { app.rideRecorder.gpsPace.fixes == 2 }
        assertEquals("walking", 60_000, gpsEvery)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))
        fixAt(System.currentTimeMillis() + 1_000, speedKmh = 30, lat = 18.5220)
        settle { app.rideRecorder.gpsPace.fixes == 3 }
        assertEquals(0, gpsEvery)
        controller.destroy()
        assertEquals(0, gps.getLocationUpdateListeners(LocationManager.GPS_PROVIDER).size)
    }

    @Test fun `the bike's Bluetooth brings GPS back at once`() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        val adapter = BluetoothAdapter.getDefaultAdapter()
        val bike = adapter.getRemoteDevice("00:11:22:33:44:55").also { shadowOf(it).setName("MY YEZDI") }
        shadowOf(adapter).setBondedDevices(setOf(bike))
        service.onStartCommand(start, 0, 1)
        settle { live != null && shadowOf(bike).bluetoothGatts.isNotEmpty() }
        fixAt(System.currentTimeMillis() - 6 * 60_000L, speedKmh = 30)
        settle { app.rideRecorder.gpsPace.fixes == 1 }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))
        assertEquals(60_000, gpsEvery)

        // It looks for the bike for 30 seconds, then waits for a minute.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(40))
        val gatt = shadowOf(bike).bluetoothGatts.last()
        BikeGatt.services().forEach(shadowOf(gatt)::addDiscoverableService)
        BikeGatt.onItsOwnThread {
            shadowOf(gatt).gattCallback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
        }
        settle { app.dash.state.value == DashState.Connected }
        settle { gpsEvery == 0L }
        assertEquals("without a new position", 1, app.rideRecorder.gpsPace.fixes)
        controller.destroy()
    }

    @Test fun `GPS doesn't rest at a long red light`() {
        service.onStartCommand(start, 0, 1)
        settle { live != null }
        fixAt(System.currentTimeMillis() - 4 * 60_000L, speedKmh = 30)
        settle { app.rideRecorder.gpsPace.fixes == 1 }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))
        assertEquals(0, gpsEvery)
        controller.destroy()
    }

    @Test fun `the diagnostics show what a ride costs the phone`() {
        shadowOf(app.getSystemService(BatteryManager::class.java)).run {
            setIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY, 83)
            setIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER, 4_512_300)
        }
        service.onStartCommand(start, 0, 1)
        settle { live != null }
        assertTrue(app.diag.lines().any { "Ride recording started, battery 83 %, 4512 mAh" in it })
        service.onStartCommand(stop, 0, 2)
        settle { live == null }
        assertTrue(app.diag.lines().any { "Ride recording stopped, battery 83 %, 4512 mAh" in it })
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

    @Test fun `a ride that Start began ends 30 minutes after I last rode`() {
        service.onStartCommand(autoStart, 0, 5)
        settle { live != null }
        val rideId = live!!.rideId
        val parkedAt = System.currentTimeMillis() - 31 * 60_000L
        for (i in 0..4) {
            fixAt(parkedAt - (4 - i) * 10_000L, speedKmh = 30, lat = 18.5200 + i * 0.0009)
        }
        fixAt(System.currentTimeMillis() - 5 * 60_000L, speedKmh = 5, lat = 18.5250)
        settle { app.rideRecorder.gpsPace.fixes == 6 }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))
        settle { shadowOf(service).isStoppedBySelf && live == null }
        assertEquals(5, shadowOf(service).stopSelfId)
        assertTrue(app.diag.lines().any { "Ride ended by itself: not on the bike for 30 minutes" in it })
        assertNull(ShadowToast.getTextOfLatestToast())
        val saved = runBlocking { app.database.rides().ride(rideId) }!!
        assertEquals(400.0, saved.distanceMeters, 2.0)
        assertEquals(parkedAt, saved.endedAt)
    }

    @Test fun `a ride that Start began doesn't end after 20 minutes`() {
        service.onStartCommand(autoStart, 0, 1)
        settle { live != null }
        fixAt(System.currentTimeMillis() - 20 * 60_000L, speedKmh = 30)
        settle { app.rideRecorder.gpsPace.fixes == 1 }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))
        assertFalse(shadowOf(service).isStoppedBySelf)
        assertNotNull(live)
        controller.destroy()
    }

    @Test fun `a ride that Start began doesn't end while navigating`() {
        NavigationState.update(ManeuverParser.parse("350 m", "Turn left", null, null), active = true)
        service.onStartCommand(autoStart, 0, 1)
        settle { live != null }
        fixAt(System.currentTimeMillis() - 31 * 60_000L, speedKmh = 30)
        settle { app.rideRecorder.gpsPace.fixes == 1 }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))
        assertFalse(shadowOf(service).isStoppedBySelf)
        assertNotNull(live)

        NavigationState.update(null)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))
        settle { shadowOf(service).isStoppedBySelf && live == null }
        assertEquals(1, shadowOf(service).stopSelfId)
    }

    @Test fun `a ride started by hand never ends by itself`() {
        service.onStartCommand(start, 0, 1)
        settle { live != null }
        fixAt(System.currentTimeMillis() - 31 * 60_000L, speedKmh = 30)
        settle { app.rideRecorder.gpsPace.fixes == 1 }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
        assertFalse(shadowOf(service).isStoppedBySelf)
        assertNotNull(live)
        controller.destroy()
    }

    @Test fun `the place is kept when the bike's Bluetooth goes, and when the ride ends`() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        val adapter = BluetoothAdapter.getDefaultAdapter()
        val bike = adapter.getRemoteDevice("00:11:22:33:44:55").also { shadowOf(it).setName("MY YEZDI") }
        shadowOf(adapter).setBondedDevices(setOf(bike))

        // 1. Saved immediately when the bike's Bluetooth goes during a ride.
        service.onStartCommand(start, 0, 1)
        settle { live != null && shadowOf(bike).bluetoothGatts.isNotEmpty() }
        val gatt = shadowOf(bike).bluetoothGatts.last()
        BikeGatt.services().forEach(shadowOf(gatt)::addDiscoverableService)
        BikeGatt.onItsOwnThread {
            shadowOf(gatt).gattCallback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
        }
        settle { app.dash.state.value == DashState.Connected && app.dash.live.value != null }
        val speed = gatt.getService(BikeUuids.of(0x8400)).getCharacteristic(BikeUuids.of(0x8410))
        @Suppress("DEPRECATION")
        speed.value = BikeGatt.bytes("00 00")
        BikeGatt.onItsOwnThread { shadowOf(gatt).gattCallback.onCharacteristicChanged(gatt, speed) }
        settle { app.dash.live.value?.speedKmh == 0 }

        fixAt(timeMs = 10_000L, speedKmh = 0, lat = 18.5210, lng = 73.8510)
        settle { app.rideRecorder.parked == Seen(10_000L, 18.5210, 73.8510) }
        assertNull(app.parkedBike.place.value)

        BikeGatt.onItsOwnThread {
            shadowOf(gatt).gattCallback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_DISCONNECTED)
        }
        settle { app.dash.state.value != DashState.Connected && app.parkedBike.place.value != null }
        val fromBt = Seen(10_000L, 18.5210, 73.8510)
        assertEquals(fromBt, app.parkedBike.place.value)
        assertEquals(fromBt, ParkedBike(app).place.value)
        assertNotNull("saved even while the ride is still running", live)

        shadowOf(adapter).setBondedDevices(emptySet())
        service.onStartCommand(stop, 0, 2)
        settle { live == null }
        controller.destroy()

        // 2. Saved when a ride without Bluetooth is stopped by hand.
        val second = Robolectric.buildService(RideTrackingService::class.java).create()
        second.get().onStartCommand(start, 0, 1)
        settle { live != null }
        fixAt(timeMs = 20_000L, speedKmh = 30, lat = 18.5320, lng = 73.8620)
        settle { app.rideRecorder.parked == Seen(20_000L, 18.5320, 73.8620) }
        second.get().onStartCommand(stop, 0, 2)
        settle { live == null }
        val fromManual = Seen(20_000L, 18.5320, 73.8620)
        assertEquals(fromManual, app.parkedBike.place.value)
        assertEquals(fromManual, ParkedBike(app).place.value)
        second.destroy()

        // 3. Saved when a ride ends by itself after parking, ignoring the walk afterwards.
        val third = Robolectric.buildService(RideTrackingService::class.java).create()
        third.get().onStartCommand(autoStart, 0, 1)
        settle { live != null }
        val parkedAt = System.currentTimeMillis() - 31 * 60_000L
        fixAt(timeMs = parkedAt, speedKmh = 30, lat = 18.5430, lng = 73.8730)
        fixAt(timeMs = System.currentTimeMillis() - 5 * 60_000L, speedKmh = 5, lat = 18.5490, lng = 73.8790)
        settle { app.rideRecorder.gpsPace.fixes == 2 }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))
        settle { live == null }
        val fromAuto = Seen(parkedAt, 18.5430, 73.8730)
        assertEquals(fromAuto, app.parkedBike.place.value)
        assertEquals(fromAuto, ParkedBike(app).place.value)
        third.destroy()
    }

    @Test fun `the bike's speed counts while it is fresh, and falls back to GPS when silent or gone`() {
        service.onStartCommand(start, 0, 1)
        settle { live != null }

        val standing = BikeLive().with(BikeUuids.SPEED, listOf(0, 0), whole = false, now = 0)
        app.dash.showSample(standing)
        fixAt(timeMs = 10_000L, speedKmh = 30, lat = 18.5200)
        fixAt(timeMs = 20_000L, speedKmh = 30, lat = 18.5209)
        settle { app.rideRecorder.gpsPace.fixes == 2 }
        assertEquals(0.0, live!!.speedKmh!!, 0.0)
        assertEquals(0.0, live!!.distanceMeters, 0.0)
        assertEquals(0.0, live!!.maxSpeedKmh, 0.0)

        app.dash.showSample(BikeLive().with(BikeUuids.SPEED, listOf(42, 0), whole = false, now = 0))
        fixAt(timeMs = 30_000L, speedKmh = 30, lat = 18.5218)
        settle { app.rideRecorder.gpsPace.fixes == 3 }
        assertEquals(42.0, live!!.speedKmh!!, 0.0)
        assertEquals(42.0, live!!.maxSpeedKmh, 0.0)
        val atBike = Seen(30_000L, 18.5218, 73.85)
        assertEquals(atBike, app.rideRecorder.parked)

        // Stale bike numbers are ignored: GPS counts again and parked stays where the bike was.
        app.dash.showSample(standing.aged(5_000))
        val distanceBeforeStale = live!!.distanceMeters
        fixAt(timeMs = 40_000L, speedKmh = 30, lat = 18.5227)
        settle { app.rideRecorder.gpsPace.fixes == 4 }
        assertEquals(30.0, live!!.speedKmh!!, 0.01)
        assertEquals(distanceBeforeStale + 100.0, live!!.distanceMeters, 2.0)
        assertEquals(atBike, app.rideRecorder.parked)

        // Disconnected (no BikeLive): GPS counts again and parked stays where the bike was.
        app.dash.showSample(null)
        val distanceBeforeGone = live!!.distanceMeters
        fixAt(timeMs = 50_000L, speedKmh = 35, lat = 18.5236)
        settle { app.rideRecorder.gpsPace.fixes == 5 }
        assertEquals(35.0, live!!.speedKmh!!, 0.01)
        assertEquals(distanceBeforeGone + 100.0, live!!.distanceMeters, 2.0)
        assertEquals(atBike, app.rideRecorder.parked)

        controller.destroy()
    }
}

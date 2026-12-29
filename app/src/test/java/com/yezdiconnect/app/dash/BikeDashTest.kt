package com.yezdiconnect.app.dash

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.ble.GattText
import com.yezdiconnect.app.nav.ManeuverParser
import com.yezdiconnect.app.protocol.BikeUuids
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowBluetoothGatt
import java.time.Duration
import java.time.LocalTime

/** The bike's side of the connection: notes every write and confirms it, as the bike does. */
@Implements(BluetoothGatt::class)
class BikeGatt : ShadowBluetoothGatt() {
    @RealObject private lateinit var gatt: BluetoothGatt

    @Suppress("DEPRECATION")
    @Implementation
    override fun writeCharacteristic(characteristic: BluetoothGattCharacteristic): Boolean {
        written += "${characteristic.uuid.toString().takeLast(4)}: ${GattText.hex(characteristic.value)}"
        gattCallback.onCharacteristicWrite(gatt, characteristic, answer)
        return true
    }

    companion object {
        val written = mutableListOf<String>()
        var answer = BluetoothGatt.GATT_SUCCESS

        /** Every service and characteristic that the rider's bike lists and that can be written. */
        fun services(): List<BluetoothGattService> = mapOf(
            0x8100 to listOf(0x8110), 0x8200 to listOf(0x8210, 0x8220, 0x8230), 0x8300 to listOf(0x8310), 0x8500 to listOf(0x8510),
            0x8600 to listOf(0x8620), 0x9000 to listOf(0x9100, 0x9200, 0x9300),
        ).map { (service, characteristics) ->
            BluetoothGattService(BikeUuids.of(service), BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
                for (c in characteristics) {
                    addCharacteristic(BluetoothGattCharacteristic(BikeUuids.of(c), BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE))
                }
            }
        }
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31], shadows = [BikeGatt::class])
class BikeDashTest {
    private val app = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val adapter = BluetoothAdapter.getDefaultAdapter()
    private val bike = adapter.getRemoteDevice("00:11:22:33:44:55")
    private val dash = BikeDash(app, CoroutineScope(SupervisorJob() + Dispatchers.Default), app.diag, DashArrows(app)) { LocalTime.of(18, 5, 49) }

    private val left = turn("350 m", "Turn left onto MG Road", "8.6 km")
    private val leftNearer = turn("300 m", "Turn left onto MG Road", "8.5 km")

    private fun turn(distance: String, text: String, remaining: String) = ManeuverParser.parse(distance, text, null, "21 min · $remaining · 9:15 pm ETA")!!

    @Before fun paired() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        shadowOf(bike).setName("MY YEZDI")
        val headset = adapter.getRemoteDevice("00:11:22:33:44:66").also { shadowOf(it).setName("Headset") }
        shadowOf(adapter).setBondedDevices(linkedSetOf(headset, bike))
        BikeGatt.written.clear()
        BikeGatt.answer = BluetoothGatt.GATT_SUCCESS
    }

    @After fun `nothing else on the bike is ever written`() {
        val allowed = setOf("8510", "8210", "8220", "8230")
        assertEquals(emptyList<String>(), BikeGatt.written.filter { it.take(4) !in allowed })
    }

    private val connections: List<BluetoothGatt> get() = shadowOf(bike).bluetoothGatts

    private fun pass(seconds: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    private fun answer(status: Int, state: Int) {
        val gatt = connections.last()
        shadowOf(gatt).gattCallback.onConnectionStateChange(gatt, status, state)
        pass()
    }

    private fun bikeAnswers() {
        BikeGatt.services().forEach(shadowOf(connections.last())::addDiscoverableService)
        answer(BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
    }

    private fun written(): List<String> = BikeGatt.written.toList().also { BikeGatt.written.clear() }

    private fun closed(gatt: BluetoothGatt) = shadowOf(gatt).isClosed

    private val leftOnDash = listOf("8210: 05", "8220: 5E 01", "8230: 08 00 06")
    private val nothingOnDash = listOf("8210: 64", "8220: 00 00", "8230: 00 00 00")

    @Test fun `the first turn connects to the paired bike, sets its clock and shows the turn`() {
        dash.showManeuver(left)
        assertEquals(DashState.Searching, dash.state.value)
        assertEquals(1, connections.size)
        assertEquals(emptyList<String>(), written())
        bikeAnswers()
        assertEquals("18:05:49, in the form of the official app", listOf("8510: 12 05 31") + leftOnDash, written())
        assertEquals(DashState.Connected, dash.state.value)
    }

    @Test fun `a new turn is shown at once, the same one not again`() {
        dash.showManeuver(left); bikeAnswers(); written()
        dash.showManeuver(left); pass()
        assertEquals(emptyList<String>(), written())
        dash.showManeuver(leftNearer); pass()
        assertEquals(listOf("8210: 05", "8220: 2C 01", "8230: 08 00 05"), written())
    }

    @Test fun `it tries again when the bike doesn't answer`() {
        dash.showManeuver(left)
        answer(133, BluetoothProfile.STATE_DISCONNECTED)
        assertTrue(closed(connections[0]))
        dash.showManeuver(leftNearer)
        pass(5)
        assertEquals(2, connections.size)
        pass(31) // no answer at all
        assertTrue(closed(connections[1]))
        pass(5)
        bikeAnswers()
        assertEquals("the newest turn", "8220: 2C 01", written()[2])
    }

    @Test fun `after a lost connection the turn is shown again`() {
        dash.showManeuver(left); bikeAnswers(); written()
        answer(8, BluetoothProfile.STATE_DISCONNECTED)
        assertEquals(DashState.Searching, dash.state.value)
        assertTrue(closed(connections[0]))
        pass(5)
        bikeAnswers()
        assertEquals(leftOnDash, written().drop(1))
    }

    @Test fun `when navigation ends the arrow goes at once, the connection 10 seconds later`() {
        dash.showManeuver(left); bikeAnswers(); written()
        dash.clear(); pass()
        assertEquals(nothingOnDash, written())
        pass(9)
        assertFalse(closed(connections[0]))
        pass(2)
        assertTrue(closed(connections[0]))
        assertEquals(DashState.Off, dash.state.value)
        assertEquals(emptyList<String>(), written())
        assertEquals(1, connections.size)
    }

    @Test fun `a new route right after the old one keeps the connection`() {
        dash.showManeuver(left); bikeAnswers()
        dash.clear(); pass(5); written()
        dash.showManeuver(left); pass(20)
        assertEquals(leftOnDash, written())
        assertEquals(1, connections.size)
        assertFalse(closed(connections[0]))
    }

    @Test fun `it stops looking for the bike when navigation ends`() {
        dash.showManeuver(left)
        dash.clear(); pass()
        assertTrue(closed(connections[0]))
        assertEquals(DashState.Off, dash.state.value)
        pass(60)
        assertEquals(1, connections.size)
    }

    @Test fun `rerouting is shown the way the official app does it`() {
        dash.showManeuver(left); bikeAnswers(); written()
        dash.showRerouting(); pass()
        assertEquals(listOf("8210: 28", "8220: 00 00", "8230: 00 00 00"), written())
    }

    @Test fun `the arrow test shows each number with itself as the distance`() {
        dash.test(14); bikeAnswers()
        assertEquals(listOf("8210: 0E", "8220: 0E 00", "8230: 0E 00 00"), written().drop(1))
    }

    @Test fun `nothing happens without a turn, a paired bike or the permission`() {
        dash.clear(); pass(60)
        assertEquals(0, connections.size)
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        dash.showManeuver(left); pass(60)
        assertNull(dash.bike())
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(adapter).setBondedDevices(emptySet())
        dash.showManeuver(left); pass(60)
        assertEquals(0, connections.size)
        assertEquals(DashState.Off, dash.state.value)
        shadowOf(adapter).setBondedDevices(setOf(bike)) // Bluetooth was only just switched on
        dash.showManeuver(leftNearer)
        assertEquals(1, connections.size)
    }

    @Test fun `a refused message doesn't stop the next turn, and the reason is in the diagnostics once`() {
        BikeGatt.answer = 5
        dash.showManeuver(left); bikeAnswers()
        assertEquals(4, written().size)
        assertEquals(1, app.diag.lines().count { "pairing needed" in it })
        BikeGatt.answer = BluetoothGatt.GATT_SUCCESS
        dash.showManeuver(leftNearer); pass()
        assertEquals(3, written().size)
    }

    @Test fun `no road name gets into the diagnostics from here`() {
        dash.showManeuver(left); bikeAnswers()
        val log = app.diag.lines().filter { " DASH" in it }.joinToString("\n")
        assertTrue(log, "TURN_LEFT 350 m" in log)
        assertFalse(log, "MG Road" in log)
    }
}

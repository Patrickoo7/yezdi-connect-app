package com.yezdiconnect.app.dash

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.os.Handler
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
import java.util.UUID
import kotlin.concurrent.thread

/** The bike's side of the connection, with Android's rule in front of it: no new request while one is unanswered. */
@Implements(BluetoothGatt::class)
class BikeGatt : ShadowBluetoothGatt() {
    @RealObject private lateinit var gatt: BluetoothGatt
    private var busy = false

    private fun request(address: String, answer: () -> Unit): Boolean {
        if (busy) {
            refused++
            return false
        }
        busy = true
        if (silent || address in ignored) return true
        val answered = {
            busy = false
            onItsOwnThread(answer)
        }
        if (answerMs == 0L) answered() else Handler(Looper.getMainLooper()).postDelayed(answered, answerMs)
        return true
    }

    @Implementation
    override fun discoverServices(): Boolean {
        Handler(Looper.getMainLooper()).post { onItsOwnThread { super.discoverServices() } }
        return true
    }

    @Suppress("DEPRECATION")
    @Implementation
    override fun writeCharacteristic(characteristic: BluetoothGattCharacteristic): Boolean {
        val id = characteristic.uuid.toString().takeLast(4)
        val message = "$id: ${GattText.hex(characteristic.value)}"
        return request(id) { gattCallback.onCharacteristicWrite(gatt, characteristic, answer) }.also { if (it) written += message }
    }

    @Suppress("DEPRECATION")
    @Implementation
    override fun readCharacteristic(characteristic: BluetoothGattCharacteristic): Boolean {
        val id = characteristic.uuid.toString().takeLast(4)
        return request(id) {
            characteristic.value = bytes(values[id] ?: "00 00 00 00")
            gattCallback.onCharacteristicRead(gatt, characteristic, BluetoothGatt.GATT_SUCCESS)
        }.also { if (it) read += id }
    }

    @Suppress("DEPRECATION")
    @Implementation
    override fun writeDescriptor(descriptor: BluetoothGattDescriptor): Boolean {
        val id = descriptor.characteristic.uuid.toString().takeLast(4)
        val status = if (failingSubscriptions > 0) 133 else BluetoothGatt.GATT_SUCCESS
        return request(id) { gattCallback.onDescriptorWrite(gatt, descriptor, status) }.also {
            if (!it) return@also
            if (failingSubscriptions > 0) failingSubscriptions-- else subscribed += "$id: ${GattText.hex(descriptor.value)}"
        }
    }

    @Suppress("DEPRECATION")
    @Implementation
    override fun readDescriptor(descriptor: BluetoothGattDescriptor): Boolean {
        val id = descriptor.characteristic.uuid.toString().takeLast(4)
        return request(id) {
            descriptor.value = names[id]?.toByteArray() ?: ByteArray(0)
            gattCallback.onDescriptorRead(gatt, descriptor, BluetoothGatt.GATT_SUCCESS)
        }.also { if (it) read += id }
    }

    companion object {
        val written: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        @Volatile var answer = BluetoothGatt.GATT_SUCCESS
        val read: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val subscribed: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        /** What the bike answers when it is read. */
        val values: MutableMap<String, String> = java.util.concurrent.ConcurrentHashMap()
        /** What the bike answers for each address's 2901 user-description descriptor. */
        val names: MutableMap<String, String> = java.util.concurrent.ConcurrentHashMap()
        /** Whether it leaves every request without an answer. */
        @Volatile var silent = false
        /** Addresses about which it leaves every request without an answer. */
        val ignored: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        /** How long an answer takes: about 90 ms on the real bike. */
        @Volatile var answerMs = 0L
        @Volatile var failingSubscriptions = 0
        /** Requests that Android didn't take because one was open. */
        @Volatile var refused = 0

        fun reset() {
            listOf(written, read, subscribed, ignored).forEach { it.clear() }
            values.clear()
            names.clear()
            silent = false
            answerMs = 0
            failingSubscriptions = 0
            refused = 0
            answer = BluetoothGatt.GATT_SUCCESS
        }

        /** Where Android tells everything about a connection. */
        fun onItsOwnThread(block: () -> Unit) = thread(block = block).join()

        fun bytes(hex: String) = hex.split(' ').map { it.toInt(16).toByte() }.toByteArray()

        /** Every service and characteristic that the rider's bike lists. */
        fun services(): List<BluetoothGattService> = mapOf(
            0x8100 to listOf(0x8110), 0x8200 to listOf(0x8210, 0x8220, 0x8230), 0x8300 to listOf(0x8310),
            0x8400 to listOf(0x8410, 0x8420, 0x8430, 0x8440, 0x8450, 0x8460, 0x8470, 0x8480), 0x8500 to listOf(0x8510),
            0x8600 to listOf(0x8610, 0x8620), 0x9000 to listOf(0x9100, 0x9200, 0x9300),
        ).map { (service, characteristics) ->
            BluetoothGattService(BikeUuids.of(service), BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
                for (c in characteristics) {
                    val speaks = service == 0x8400 || c == 0x8610
                    val properties = if (speaks) BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_INDICATE else BluetoothGattCharacteristic.PROPERTY_WRITE
                    val characteristic = BluetoothGattCharacteristic(BikeUuids.of(c), properties, BluetoothGattCharacteristic.PERMISSION_WRITE)
                    if (speaks) characteristic.addDescriptor(BluetoothGattDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"), BluetoothGattDescriptor.PERMISSION_WRITE))
                    characteristic.addDescriptor(BluetoothGattDescriptor(UUID.fromString("00002901-0000-1000-8000-00805f9b34fb"), BluetoothGattDescriptor.PERMISSION_READ))
                    addCharacteristic(characteristic)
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
    private var bars: Int? = null
    private val dash = BikeDash(app, CoroutineScope(SupervisorJob() + Dispatchers.Default), app.diag, DashArrows(app), bars = { bars }) { LocalTime.of(18, 5, 49) }

    private val left = turn("350 m", "Turn left onto MG Road", "8.6 km")
    private val leftNearer = turn("300 m", "Turn left onto MG Road", "8.5 km")

    private fun turn(distance: String, text: String, remaining: String) = ManeuverParser.parse(distance, text, null, "21 min · $remaining · 9:15 pm ETA")!!

    @Before fun paired() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        shadowOf(bike).setName("MY YEZDI")
        val headset = adapter.getRemoteDevice("00:11:22:33:44:66").also { shadowOf(it).setName("Headset") }
        shadowOf(adapter).setBondedDevices(linkedSetOf(headset, bike))
        BikeGatt.reset()
    }

    @After fun `nothing else on the bike is ever written`() {
        val allowed = setOf("8510", "8210", "8220", "8230", "8310")
        assertEquals(emptyList<String>(), BikeGatt.written.filter { it.take(4) !in allowed })
    }

    private val connections: List<BluetoothGatt> get() = shadowOf(bike).bluetoothGatts

    private fun pass(seconds: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    private fun answer(status: Int, state: Int) {
        val gatt = connections.last()
        BikeGatt.onItsOwnThread { shadowOf(gatt).gattCallback.onConnectionStateChange(gatt, status, state) }
        pass()
    }

    private fun bikeAnswers() {
        BikeGatt.services().forEach(shadowOf(connections.last())::addDiscoverableService)
        answer(BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
    }

    private fun written(): List<String> = BikeGatt.written.toList().also { BikeGatt.written.clear() }

    private fun closed(gatt: BluetoothGatt) = shadowOf(gatt).isClosed

    private val leftOnDash = listOf("8210: 05", "8220: 5E 01", "8230: 08 00 06")
    private val leftNearerOnDash = listOf("8210: 05", "8220: 2C 01", "8230: 08 00 05")
    private val nothingOnDash = listOf("8210: 1A", "8220: 00 00", "8230: 00 00 00")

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

    @Test fun `when navigation ends the arrow goes at once, the connection a minute later`() {
        dash.showManeuver(left); bikeAnswers(); written()
        dash.clear(); pass()
        assertEquals(nothingOnDash, written())
        pass(59)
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
        assertEquals(DashState.NoBike, dash.state.value)
        shadowOf(adapter).setBondedDevices(setOf(bike)) // Bluetooth was only just switched on
        pass(5)
        assertEquals(1, connections.size)
        assertEquals(DashState.Searching, dash.state.value)
    }

    // --- the bike's own numbers ---

    private fun watch(on: Boolean = true, who: Watcher = Watcher.BikeTab) {
        dash.watch(who, on)
        pass()
    }

    @Suppress("DEPRECATION")
    private fun says(address: Int, hex: String) {
        val gatt = connections.last()
        val characteristic = gatt.getService(BikeUuids.of(0x8400)).getCharacteristic(BikeUuids.of(address))
        characteristic.value = BikeGatt.bytes(hex)
        BikeGatt.onItsOwnThread { shadowOf(gatt).gattCallback.onCharacteristicChanged(gatt, characteristic) }
        pass()
    }

    private val live get() = dash.live.value

    @Test fun `with the Bike tab open it listens to the bike, reads the rest, and sets the clock`() {
        watch()
        assertEquals(1, connections.size)
        assertNull(live)
        bikeAnswers()
        assertEquals(DashState.Connected, dash.state.value)
        assertEquals("02 00 asks for messages that Android confirms", listOf("8410", "8420", "8430", "8440", "8460", "8470").map { "$it: 02 00" }, BikeGatt.subscribed)
        says(0x8410, "1B 00")
        says(0x8420, "0E C5")
        assertEquals(27 to 3_781, live!!.speedKmh to live!!.rpm)
        assertNull("zeros so far", live!!.fuelBars)
        BikeGatt.values += mapOf("8430" to "05 03 01", "8440" to "00 3E 8D 00", "8460" to "00 01 00 00 00 7E", "8470" to "16 00 70")
        pass(4)
        says(0x8410, "1B 00")
        assertEquals("27 km/h, 3781 rpm, gear 3 (may be old), fuel 5, 22 km/l, range 112 km, odometer 1601.3 km, 12.6 V, lamps: Engine", live.toString())
        assertEquals(listOf("8510: 12 05 31"), written())
    }

    @Test fun `it asks for the gear every second, and for the others in turn`() {
        watch(); bikeAnswers(); BikeGatt.read.clear()
        pass(6)
        assertEquals(6, BikeGatt.read.count { it == "8430" })
        assertEquals(listOf(2, 2, 2), listOf("8440", "8460", "8470").map { id -> BikeGatt.read.count { it == id } })
    }

    @Test fun `turns and numbers share one connection`() {
        watch(); bikeAnswers()
        dash.showManeuver(left); pass()
        assertEquals(listOf("8510: 12 05 31") + leftOnDash, written())
        dash.clear(); pass()
        assertEquals(nothingOnDash, written())
        pass(300)
        assertEquals("the tab is still open", 1, connections.size)
        assertFalse(closed(connections[0]))
    }

    @Test fun `the bike is only asked while someone wants to know`() {
        dash.showManeuver(left); bikeAnswers(); pass(10)
        assertEquals(emptyList<String>(), BikeGatt.read + BikeGatt.subscribed)
        assertNull(live)
        watch(who = Watcher.Ride)
        watch()
        says(0x8410, "1B 00")
        watch(false)
        assertEquals("the ride goes on", 27, live!!.speedKmh)
        watch(false, Watcher.Ride)
        BikeGatt.read.clear()
        pass(10)
        assertEquals(emptyList<String>(), BikeGatt.read)
        assertFalse("there are still turns to show", closed(connections[0]))
        assertEquals(1, connections.size)
    }

    @Test fun `on the way with the map it only listens, so that no open question holds up a turn`() {
        watch(who = Watcher.Ride); bikeAnswers(); pass(3)
        dash.showManeuver(left); pass(2)
        fun asked(seconds: Long): List<String> {
            BikeGatt.read.clear()
            pass(seconds)
            return BikeGatt.read.toList()
        }
        assertEquals(emptyList<String>(), asked(10))
        says(0x8410, "1B 00")
        assertEquals("its own messages still count", 27, live!!.speedKmh)
        watch()
        assertTrue("the rider looks at the numbers", "8430" in asked(3))
        watch(false); pass(1)
        assertEquals(emptyList<String>(), asked(10))
        dash.clear()
        assertEquals("arrived", emptyList<String>(), asked(3))
        assertEquals(1, connections.size)
    }

    @Test fun `a ride that nobody looks at asks the bike nothing`() {
        watch(who = Watcher.Ride); bikeAnswers(); pass(60)
        assertEquals(emptyList<String>(), BikeGatt.read)
        says(0x8410, "1B 00")
        assertEquals("its own messages still count", 27, live!!.speedKmh)
        watch(); pass(2)
        assertTrue("the rider looks at the numbers", "8430" in BikeGatt.read)
    }

    @Test fun `on the way with the map a message of the bike is followed by one read`() {
        watch(who = Watcher.Ride)
        dash.showManeuver(left)
        bikeAnswers()
        pass(2)
        BikeGatt.values["8460"] = "00 01 00 00 00 93"
        BikeGatt.read.clear()
        says(0x8460, "00 01")
        pass(2)
        assertEquals(listOf("8460"), BikeGatt.read)
        assertEquals(listOf(Lamp.Engine), live!!.lamps)
        assertTrue(live!!.allLampsKnown)
        assertEquals(14.7, live!!.volts!!, 0.001)
        BikeGatt.read.clear()
        pass(10)
        assertEquals(emptyList<String>(), BikeGatt.read)
    }

    @Test fun `after a pause it reads everything at once, so that no old number looks new`() {
        BikeGatt.values["8470"] = "16 00 70"
        watch(); bikeAnswers()
        assertEquals("not one after the other", 112, live!!.rangeKm)
        dash.showManeuver(left)
        watch(false); pass(600)
        BikeGatt.values["8470"] = "17 00 3C"
        BikeGatt.read.clear()
        watch()
        assertEquals(60, live!!.rangeKm)
        assertEquals(listOf("8430", "8440", "8460", "8470"), BikeGatt.read)
    }

    @Test fun `silence makes the numbers old, the next message new again`() {
        watch(); bikeAnswers()
        says(0x8410, "1B 00")
        pass(3)
        assertFalse(live!!.stale)
        pass(2)
        assertTrue(live!!.stale)
        says(0x8410, "1C 00")
        assertFalse(live!!.stale)
    }

    @Test fun `who looks at another tab for less than a minute keeps the connection and the numbers`() {
        watch(); bikeAnswers()
        BikeGatt.values["8430"] = "05 03 01"
        says(0x8410, "1B 00"); pass(2)
        assertEquals(5, live!!.fuelBars)
        BikeGatt.subscribed.clear()
        watch(false); watch() // the phone is turned sideways
        assertEquals(27 to 5, live!!.speedKmh to live!!.fuelBars)
        assertEquals("it still listens", emptyList<String>(), BikeGatt.subscribed)
        watch(false); pass(50)
        assertTrue("they got old meanwhile", live!!.stale)
        watch(); pass(120)
        assertEquals(5, live!!.fuelBars)
        assertEquals(1, connections.size)
        assertEquals(DashState.Connected, dash.state.value)
        watch(false); pass(61)
        assertTrue(closed(connections[0]))
        assertEquals(DashState.Off, dash.state.value)
    }

    @Test fun `a lost connection takes the numbers with it, and comes back by itself`() {
        watch(); bikeAnswers()
        says(0x8410, "1B 00")
        answer(8, BluetoothProfile.STATE_DISCONNECTED)
        assertNull(live)
        pass(5)
        bikeAnswers()
        says(0x8410, "1C 00")
        assertEquals(28, live!!.speedKmh)
    }

    @Test fun `a turn left over from a broken connection goes when the bike is there again`() {
        dash.showManeuver(left); bikeAnswers()
        answer(8, BluetoothProfile.STATE_DISCONNECTED)
        dash.clear(); written()
        watch(); pass(5); bikeAnswers()
        assertEquals(nothingOnDash, written().drop(1))
    }

    @Test fun `it never asks while a question is open, and a turn goes out in between`() {
        BikeGatt.answerMs = 90
        watch(); bikeAnswers()
        pass(5)
        for (n in 1..20) {
            dash.showManeuver(if (n % 2 == 0) left else leftNearer)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(737))
            assertEquals("turn $n", if (n % 2 == 0) leftOnDash else leftNearerOnDash, written().takeLast(3))
        }
        dash.clear(); pass(1)
        assertEquals(nothingOnDash, written())
        BikeGatt.read.clear()
        while (BikeGatt.read.isEmpty()) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
        watch(false) // in the middle of this question
        dash.showManeuver(left); pass(1)
        assertEquals(leftOnDash, written())
        assertEquals("Android would have refused these", 0, BikeGatt.refused)
    }

    @Test fun `a question without an answer ends the connection, and the next one shows the turn`() {
        watch(); bikeAnswers(); pass(2)
        BikeGatt.silent = true
        pass(1)
        dash.showManeuver(left)
        pass(5)
        assertTrue("nothing else gets through on it", closed(connections[0]))
        assertTrue("which question it was is the only clue", app.diag.lines().any { "Connection lost: no answer from 8430" in it })
        BikeGatt.silent = false
        pass(5)
        bikeAnswers()
        assertEquals(leftOnDash, written().takeLast(3))
        dash.clear(); pass(1)
        assertEquals(nothingOnDash, written())
    }

    @Test fun `the turn goes first, and an address that the bike ignores can't keep turns off the dash`() {
        BikeGatt.ignored += "8410"
        watch(who = Watcher.Ride)
        dash.showManeuver(left); bikeAnswers()
        for (n in 0..1) {
            assertEquals(leftOnDash, written().drop(1))
            pass(5)
            assertTrue("nothing else gets through any more", closed(connections[n]))
            pass(5); bikeAnswers()
        }
        assertEquals(leftOnDash, written().drop(1))
        pass(60)
        assertEquals("only turns now, so there are no more gaps", 3, connections.size)
        dash.showManeuver(leftNearer); pass()
        assertEquals(leftNearerOnDash, written())
        BikeGatt.ignored.clear()
        BikeGatt.subscribed.clear()
        dash.clear(); pass(2)
        assertEquals("the ride goes on, so it listens again", 6, BikeGatt.subscribed.size)
    }

    @Test fun `after a fuel stop the bike's numbers are back, also when the ignition went off in the middle of a question`() {
        BikeGatt.values["8430"] = "05 03 01"
        watch()
        dash.showManeuver(left); bikeAnswers()
        for (stop in 1..3) {
            pass(3)
            assertEquals("before stop $stop", 5, live!!.fuelBars)
            BikeGatt.silent = true // the ignition is off, and the phone hasn't noticed yet
            pass(12)
            assertTrue(closed(connections[connections.size - 2]))
            assertNull(live)
            BikeGatt.silent = false
            bikeAnswers()
        }
        pass(3)
        assertEquals(5, live!!.fuelBars)
    }

    @Test fun `a turn that is left over at the end of a recorded ride goes soon`() {
        watch(who = Watcher.Ride)
        dash.showManeuver(left); bikeAnswers()
        BikeGatt.silent = true
        dash.clear(); pass(5) // the connection breaks just when the arrow should go
        BikeGatt.silent = false
        written()
        pass(5)
        assertEquals("not only after a minute", 2, connections.size)
        bikeAnswers()
        assertEquals(nothingOnDash, written().drop(1))
    }

    @Test fun `a subscription that fails is tried again, and the diagnostics say why`() {
        BikeGatt.failingSubscriptions = 3
        watch(); bikeAnswers()
        assertEquals(listOf("8440", "8460", "8470").map { "$it: 02 00" }, BikeGatt.subscribed)
        pass(2)
        assertEquals(setOf("8410", "8420", "8430", "8440", "8460", "8470"), BikeGatt.subscribed.map { it.take(4) }.toSet())
        assertTrue(app.diag.lines().any { "8410" in it && "133" in it })
    }

    @Test fun `a recorded ride without the bike looks for it only now and then`() {
        watch(who = Watcher.Ride)
        answer(133, BluetoothProfile.STATE_DISCONNECTED)
        pass(50)
        assertEquals("to spare the battery", 1, connections.size)
        pass(11)
        assertEquals(2, connections.size)
        answer(133, BluetoothProfile.STATE_DISCONNECTED)
        watch() // now the rider looks
        pass(5)
        assertEquals(3, connections.size)
    }

    @Test fun `the diagnostics show each new slow value once, and how it came`() {
        watch(); bikeAnswers()
        BikeGatt.values["8430"] = "05 03 01"
        pass(10)
        says(0x8430, "05 04")
        says(0x8410, "1B 00")
        assertEquals(listOf("8430 05 03 01 (read)", "8430 05 04 (sent)"), app.diag.lines().filter { " BIKE" in it }.map { it.substringAfter("BIKE").trim() })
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

    // --- clock and signal bars ---

    @Test fun `connecting sets the clock at once, also when nobody navigates`() {
        watch(); bikeAnswers()
        assertEquals(listOf("8510: 12 05 31"), written())
        pass(120)
        assertEquals(emptyList<String>(), written())
        answer(8, BluetoothProfile.STATE_DISCONNECTED)
        pass(5); bikeAnswers()
        assertEquals(listOf("8510: 12 05 31"), written())
    }

    @Test fun `the signal bars follow the phone, and are only sent when they change`() {
        bars = 3
        dash.showManeuver(left); bikeAnswers()
        assertEquals(listOf("8510: 12 05 31") + leftOnDash + "8310: 03", written())
        pass(30)
        assertEquals(emptyList<String>(), written())
        bars = 5
        pass(10)
        assertEquals(listOf("8310: 05"), written())
    }

    @Test fun `a phone that can't tell its signal sends none`() {
        bars = null
        dash.showManeuver(left); bikeAnswers()
        pass(30)
        assertEquals(listOf("8510: 12 05 31") + leftOnDash, written())
    }

    @Test fun `a bike that ignores the signal bars still gets its turns`() {
        BikeGatt.ignored += "8310"
        bars = 3
        dash.showManeuver(left); bikeAnswers()
        for (n in 0..1) {
            assertEquals(listOf("8510: 12 05 31") + leftOnDash + "8310: 03", written())
            pass(5)
            assertTrue("nothing else gets through any more", closed(connections[n]))
            pass(5); bikeAnswers()
        }
        assertEquals(listOf("8510: 12 05 31") + leftOnDash, written())
        pass(60)
        assertEquals("no more signal messages, so the connection stays", 3, connections.size)
        assertFalse(closed(connections[2]))
        dash.showManeuver(leftNearer); pass()
        assertEquals(leftNearerOnDash, written())
    }

    @Test fun `after arriving the flag stays for half a minute, then the dash is empty`() {
        dash.showManeuver(left); bikeAnswers(); written()
        dash.arrived(); pass()
        assertEquals(listOf("8210: 24", "8220: 00 00", "8230: 00 00 00"), written())
        pass(29)
        assertEquals(emptyList<String>(), written())
        pass(2)
        assertEquals(nothingOnDash, written())
    }

    @Test fun `a new navigation takes its place at once`() {
        dash.showManeuver(left); bikeAnswers(); written()
        dash.arrived(); pass()
        assertEquals(listOf("8210: 24", "8220: 00 00", "8230: 00 00 00"), written())
        pass(10)
        dash.showManeuver(leftNearer); pass()
        assertEquals(leftNearerOnDash, written())
        pass(30)
        assertEquals("the old arrival timer was cancelled", emptyList<String>(), written())
    }

    @Test fun `arriving without a connection does not start looking for the bike, and clear cancels the flag`() {
        dash.arrived(); pass(35)
        assertEquals(0, connections.size)
        assertEquals(DashState.Off, dash.state.value)

        dash.showManeuver(left)
        assertEquals(DashState.Searching, dash.state.value)
        dash.arrived(); pass()
        assertTrue(closed(connections[0]))
        assertEquals(DashState.Off, dash.state.value)
        pass(60)
        assertEquals(1, connections.size)

        dash.showManeuver(left); bikeAnswers(); written()
        dash.arrived(); pass(); written()
        dash.clear(); pass()
        assertEquals(nothingOnDash, written())
        pass(35)
        assertEquals(emptyList<String>(), written())
    }

    @Test fun `arriving resets only-turns mode so a recorded ride listens again`() {
        BikeGatt.ignored += "8410"
        watch(who = Watcher.Ride)
        dash.showManeuver(left); bikeAnswers()
        for (n in 0..1) {
            written()
            pass(5)
            pass(5); bikeAnswers()
        }
        BikeGatt.ignored.clear()
        BikeGatt.subscribed.clear()
        dash.arrived(); pass(2)
        assertEquals(6, BikeGatt.subscribed.size)
    }

    @Test fun `losing the bike during the arrival flag stops at once instead of searching again`() {
        dash.showManeuver(left); bikeAnswers(); written()
        dash.arrived(); pass()
        assertEquals(listOf("8210: 24", "8220: 00 00", "8230: 00 00 00"), written())
        pass(5)
        answer(8, BluetoothProfile.STATE_DISCONNECTED)
        assertEquals(DashState.Off, dash.state.value)
        assertTrue(closed(connections[0]))
        pass(35)
        assertEquals(1, connections.size)
        assertEquals(DashState.Off, dash.state.value)
    }

    @Test fun `a bike that leaves the new reads open keeps its turns after two broken connections`() {
        watch(who = Watcher.Ride)
        dash.showManeuver(left); bikeAnswers(); pass(2)
        repeat(2) {
            BikeGatt.ignored += "8460"; says(0x8460, "00 01"); pass(7)
            BikeGatt.ignored.clear(); pass(5); bikeAnswers(); pass(2)
        }
        BikeGatt.ignored += "8460"; says(0x8460, "00 01"); pass(12)
        assertEquals("after the third message nothing is asked any more", 3, connections.size)
        assertFalse(closed(connections[2]))
    }

    @Test fun `the clock and the first turn go out in one piece, also when the bike takes its time`() {
        BikeGatt.answerMs = 90
        BikeGatt.ignored += "8410" // slipping in between, this question would keep the turn off the dash
        watch(who = Watcher.Ride)
        dash.showManeuver(left); bikeAnswers(); pass(1)
        assertEquals(listOf("8510: 12 05 31") + leftOnDash, written())
    }
}

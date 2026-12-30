package com.yezdiconnect.app.bike

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.dash.BikeGatt
import com.yezdiconnect.app.diag.DiagLog
import com.yezdiconnect.app.protocol.BikeUuids
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31], shadows = [BikeGatt::class])
class BikeRecorderTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val bike = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:55")
    private val diag = DiagLog()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var recorder: BikeRecorder

    @Before fun setUp() {
        BikeGatt.reset()
        shadowOf(bike).setName("MY YEZDI")
    }

    @After fun tearDown() {
        if (::recorder.isInitialized) recorder.stop()
        scope.cancel()
    }

    private fun await(description: String, timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertTrue("timed out waiting for: $description", condition())
    }

    private fun connectRecorder(pollMs: Long = 5, opTimeoutMs: Long = 5_000): BluetoothGatt {
        recorder = BikeRecorder(context, scope, diag, pollMs = pollMs, opTimeoutMs = opTimeoutMs)
        recorder.start(bike)
        await("connectGatt") { shadowOf(bike).bluetoothGatts.isNotEmpty() }
        val gatt = shadowOf(bike).bluetoothGatts.last()
        BikeGatt.services().forEach(shadowOf(gatt)::addDiscoverableService)
        BikeGatt.onItsOwnThread {
            shadowOf(gatt).gattCallback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
        }
        await("Recording state") { recorder.state.value is RecorderState.Recording }
        return gatt
    }

    @Suppress("DEPRECATION")
    private fun bikeNotifies(gatt: BluetoothGatt, address: Int, hex: String) {
        val ch = gatt.services.firstNotNullOf { it.getCharacteristic(BikeUuids.of(address)) }
        ch.value = BikeGatt.bytes(hex)
        BikeGatt.onItsOwnThread { shadowOf(gatt).gattCallback.onCharacteristicChanged(gatt, ch) }
    }

    private fun waitForReads(address: String, count: Int) {
        val target = BikeGatt.read.count { it == address } + count
        await("$count more reads of $address") { BikeGatt.read.count { it == address } >= target }
    }

    @Test fun `a 21st recording deletes only the oldest`() {
        val dir = File(context.filesDir, "recordings").apply { mkdirs() }
        val old = (1..20).map { i -> File(dir, "old-$i.txt").apply { writeText("x"); setLastModified(i * 1_000_000L) } }
        recorder = BikeRecorder(context, scope, diag)
        recorder.start(bike)
        fun new() = dir.listFiles()!!.filter { it.name.startsWith("bike-") }
        await("new recording file") { new().isNotEmpty() }
        recorder.stop()
        assertEquals(new() + old.drop(1).reversed(), recorder.recordings())
    }

    @Test fun `the names that the bike gives its addresses are in the file`() {
        BikeGatt.names["8110"] = "Call"
        BikeGatt.names["8430"] = "Fuel and gear"
        BikeGatt.names["9100"] = "Firmware"
        BikeGatt.names["9200"] = "Flash"
        BikeGatt.names["9300"] = "Reset"
        connectRecorder()
        val file = (recorder.state.value as RecorderState.Recording).file
        recorder.stop()
        val text = file.readText()
        assertTrue(text, "NAME   8110  Call" in text)
        assertTrue(text, "NAME   8430  Fuel and gear" in text)
        assertEquals("Call", recorder.stats.value.first { it.id == "8110" }.name)
        assertEquals("Fuel and gear", recorder.stats.value.first { it.id == "8430" }.name)
        assertTrue("diag logs the names on one BIKE line", diag.lines().any { " BIKE" in it && "8110" in it && "Call" in it })
        for (forbidden in listOf("9100", "9200", "9300")) {
            assertTrue("$forbidden must never be read", forbidden !in BikeGatt.read)
            assertTrue("$forbidden must never be subscribed", BikeGatt.subscribed.none { it.startsWith(forbidden) })
            assertTrue("$forbidden must not have a NAME line", "NAME   $forbidden" !in text)
        }
    }

    @Test fun `it keeps reading everything and writes only changes`() {
        BikeGatt.values["8430"] = "05 00 01"
        connectRecorder()
        val file = (recorder.state.value as RecorderState.Recording).file
        waitForReads("8430", 2)
        BikeGatt.values["8430"] = "05 00 02"
        waitForReads("8430", 3)
        recorder.stop()
        val lines = file.readLines().filter { "READ   8430" in it }
        assertEquals(lines.joinToString("\n"), 2, lines.size)
        assertTrue(lines[0], "05 00 01" in lines[0])
        assertTrue(lines[1], "05 00 02" in lines[1])
    }

    @Test fun `a step is answered when the bike tells something new`() {
        BikeGatt.values["8430"] = "05 00 01"
        BikeGatt.values["8460"] = "00 01 00 00 00 7E"
        BikeGatt.values["8450"] = "00 00 01 00 00 02"
        BikeGatt.values["8480"] = "00 00"
        BikeGatt.values["8610"] = "00"
        val gatt = connectRecorder()
        await("initial wait ends") { recorder.waitingSince.value == null }

        recorder.mark("Rain mode")
        assertNotNull(recorder.waitingSince.value)

        // Speed, revs, fuel bar and voltage changes do not end the wait.
        BikeGatt.values["8410"] = "1B 00"
        BikeGatt.values["8420"] = "0E C5"
        BikeGatt.values["8430"] = "04 00 01"
        BikeGatt.values["8460"] = "00 01 00 00 00 7C"
        BikeGatt.values["8440"] = "00 3E 8E 00"
        BikeGatt.values["8470"] = "16 00 6F"
        bikeNotifies(gatt, 0x8410, "1C 00")
        bikeNotifies(gatt, 0x8420, "0F 00")
        waitForReads("8610", 2)
        assertNotNull("speed, revs, fuel bar and voltage must not end the wait", recorder.waitingSince.value)

        // 8430 riding mode change ends the wait.
        BikeGatt.values["8430"] = "05 00 02"
        await("8430 change ends wait") { recorder.waitingSince.value == null }

        // Handlebar button message on 8480 ends the wait.
        recorder.mark("Handlebar buttons", buttons = true)
        assertNotNull(recorder.waitingSince.value)
        bikeNotifies(gatt, 0x8480, "01 00")
        await("8480 message ends wait") { recorder.waitingSince.value == null }

        // First five bytes of 8460 (lamps), 8450 (trips), and 8610 also end the wait.
        recorder.mark("Traction control off")
        BikeGatt.values["8460"] = "00 01 00 01 00 7C"
        await("8460 lamp change ends wait") { recorder.waitingSince.value == null }

        recorder.mark("Trip reset")
        BikeGatt.values["8450"] = "00 00 00 00 00 02"
        await("8450 change ends wait") { recorder.waitingSince.value == null }

        recorder.mark("Engine started")
        BikeGatt.values["8610"] = "01"
        await("8610 change ends wait") { recorder.waitingSince.value == null }
    }

    @Test fun `the first wait ends once the bike has its real values`() {
        // Starts with zeros everywhere.
        connectRecorder()
        assertNotNull(recorder.waitingSince.value)
        waitForReads("8610", 2)
        assertNotNull("zeros don't count", recorder.waitingSince.value)

        // Bike populates its real values across multiple addresses.
        BikeGatt.values["8430"] = "05 00 01"
        BikeGatt.values["8450"] = "00 01 23 00 04 56"
        BikeGatt.values["8460"] = "00 01 00 00 00 7E"
        BikeGatt.values["8610"] = "0A"
        await("first wait ends after a complete round with non-zero 8430") { recorder.waitingSince.value == null }

        // First values must already be recorded so the first step doesn't end on them.
        recorder.mark("Rain mode")
        assertNotNull(recorder.waitingSince.value)
        waitForReads("8610", 2)
        assertNotNull("first values must not count as the answer to the first step", recorder.waitingSince.value)
    }

    @Test fun `the recorder writes nothing to the bike`() {
        BikeGatt.names["8110"] = "Call"
        BikeGatt.values["8430"] = "05 00 01"
        connectRecorder()
        await("initial wait ends") { recorder.waitingSince.value == null }
        recorder.mark("Rain mode")
        waitForReads("8430", 2)
        recorder.stop()
        assertEquals(emptyList<String>(), BikeGatt.written)
    }

    @Test fun `after a read without an answer it stops reading and only listens`() {
        BikeGatt.values["8430"] = "05 00 01"
        val gatt = connectRecorder(pollMs = 5, opTimeoutMs = 50)
        val file = (recorder.state.value as RecorderState.Recording).file
        await("initial wait ends") { recorder.waitingSince.value == null }
        BikeGatt.ignored += "8430"
        await("noted read stop") { file.readLines().any { "NOTE" in it && "8430" in it } }
        val readsAfterStop = BikeGatt.read.size
        Thread.sleep(60)
        assertEquals("no more reads after timeout", readsAfterStop, BikeGatt.read.size)
        assertEquals(1, file.readLines().count { "NOTE" in it && "8430" in it })
        bikeNotifies(gatt, 0x8410, "20 00")
        await("still records notifications") { "NOTIFY 8410  20 00" in file.readText() }
        assertNull(recorder.waitingSince.value)
    }

    // The riding mode is switched with buttons too, and the bike tells the new one only every 100 seconds.
    @Test fun `a pressed button is no answer to the step Rain mode`() {
        BikeGatt.values["8430"] = "05 00 01"
        BikeGatt.values["8480"] = "00 00"
        val gatt = connectRecorder()
        await("initial wait ends") { recorder.waitingSince.value == null }

        recorder.mark("Rain mode")
        bikeNotifies(gatt, 0x8480, "01 00")
        BikeGatt.values["8480"] = "01 00"
        waitForReads("8480", 2)
        assertNotNull("a button says nothing about the mode", recorder.waitingSince.value)

        BikeGatt.values["8430"] = "05 00 02"
        await("the new mode ends the wait") { recorder.waitingSince.value == null }
    }
}

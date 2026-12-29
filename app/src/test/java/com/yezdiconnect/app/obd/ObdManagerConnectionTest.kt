package com.yezdiconnect.app.obd

import kotlinx.coroutines.delay
import kotlinx.coroutines.cancelAndJoin
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.os.ParcelUuid
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.diag.DiagLog
import com.yezdiconnect.app.protocol.BikeUuids
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ObdManagerConnectionTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = ObdManager(context, scope, DiagLog())

    @After fun stop() = scope.cancel()

    /** A fake adapter that says when it has been closed; [before] can stall or fail a command. */
    private class Adapter(
        replies: Map<String, String> = FakeElm.canBike,
        private val before: suspend (String) -> Unit = {},
        val fake: FakeElm = FakeElm(replies),
    ) : ElmTransport {
        val closed = CompletableDeferred<Unit>()
        override suspend fun request(command: String, timeoutMs: Long): String {
            before(command)
            return fake.request(command, timeoutMs)
        }
        override fun close() { closed.complete(Unit) }
    }

    private val silentAboutFaults = FakeElm.canBike + mapOf("0101" to "NO DATA", "03" to "NO DATA")

    private fun ObdManager.connectTo(adapter: ElmTransport) = start("OBDII", "00:11:22:33:44:55", true) { adapter }

    private suspend fun <T> Flow<T>.await(match: (T) -> Boolean): T = withTimeout(10_000) { first { match(it) } }

    private suspend fun readOnce(replies: Map<String, String> = FakeElm.canBike): FaultCodes {
        manager.connectTo(Adapter(replies))
        val read = manager.faultCodes.await { it is FaultCodes.Read }
        manager.disconnect()
        return read
    }

    @Test fun `codes are read after connecting and remembered`() = runBlocking {
        val read = readOnce() as FaultCodes.Read
        assertEquals(listOf("P0133", "P0301"), read.codes.map { it.code })
        assertEquals(read, manager.faultCodes.value)
        assertEquals(read, ObdManager(context, scope, DiagLog()).faultCodes.value)
    }

    @Test fun `a failed read does not replace the last result`() = runBlocking {
        val saved = readOnce()
        manager.connectTo(Adapter(silentAboutFaults))
        manager.faultCodes.await { it is FaultCodes.Failed }
        manager.disconnect()
        assertEquals(saved, manager.faultCodes.value)
    }

    private val noCodes = FakeElm.canBike + mapOf("0101" to "41 01 00 07 E5 00", "03" to "43 00")
    private val unreadableFault = FakeElm.canBike + mapOf("0101" to "41 01 81 07 E5 00", "03" to "43 00")

    private suspend fun failOnce(replies: Map<String, String>) {
        manager.connectTo(Adapter(replies))
        manager.faultCodes.await { it is FaultCodes.Failed }
        manager.disconnect()
    }

    @Test fun `an old no codes is forgotten once the bike reports a fault`() = runBlocking {
        readOnce(noCodes)
        failOnce(unreadableFault)
        assertEquals(FaultCodes.NotRead, manager.faultCodes.value)
        assertEquals(FaultCodes.NotRead, ObdManager(context, scope, DiagLog()).faultCodes.value)
    }

    @Test fun `saved codes survive an unreadable fault, and no codes survives silence`() = runBlocking {
        val codes = readOnce()
        failOnce(unreadableFault)
        assertEquals(codes, manager.faultCodes.value)
        val none = readOnce(noCodes)
        failOnce(silentAboutFaults)
        assertEquals(none, manager.faultCodes.value)
    }

    @Test fun `a lost link brings the last result back`() = runBlocking {
        val saved = readOnce()
        var rpmRequests = 0
        manager.connectTo(
            Adapter(silentAboutFaults, before = { if (it == "010C" && ++rpmRequests == 3) throw ObdException("The adapter disconnected.") }),
        )
        manager.state.await { it is ObdState.Failed }
        manager.live.await { it == null }
        manager.faultCodes.await { it == saved }
        Unit
    }

    @Test fun `a pending code is still pending after loading`() = runBlocking {
        manager.connectTo(Adapter(FakeElm.canBike + ("07" to "47 01 02 01")))
        manager.faultCodes.await { it is FaultCodes.Read }
        manager.disconnect()
        val loaded = ObdManager(context, scope, DiagLog()).faultCodes.value as FaultCodes.Read
        assertEquals(listOf(Dtc("P0133"), Dtc("P0301"), Dtc("P0201", pending = true)), loaded.codes)
    }

    @Test fun `a read that finishes after its connection is gone publishes nothing`() = runBlocking {
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        manager.connectTo(Adapter(before = { if (it == "03") { asked.complete(Unit); answer.await() } }))
        withTimeout(10_000) { asked.await() }
        manager.disconnect()
        answer.complete(Unit)
        withTimeout(10_000) { scope.coroutineContext.job.children.forEach { it.join() } }
        assertEquals(FaultCodes.NotRead, manager.faultCodes.value)
        assertEquals(FaultCodes.NotRead, ObdManager(context, scope, DiagLog()).faultCodes.value)
    }

    /** Disconnect can only not be overtaken if the generation check and the write happen under one lock. */
    @Test fun `state and live readings are only written while the lock is held`() = runBlocking {
        val unguarded = java.util.concurrent.CopyOnWriteArrayList<Any>()
        fun <T> watch(flow: Flow<T>) = scope.launch(Dispatchers.Unconfined) {
            flow.drop(1).collect { if (!Thread.holdsLock(manager)) unguarded += it ?: "live cleared" }
        }
        watch(manager.state)
        watch(manager.live)
        manager.connectTo(Adapter(FakeElm.canBike + ("ATI" to "ELM327 v1.5"), before = { if (it == "010B") throw ObdTimeoutException("late") }))
        manager.live.await { it?.stale == true }
        manager.disconnect()
        assertEquals(emptyList<Any>(), unguarded)
    }

    @Test fun `the bike itself is refused before any connection, classic or LE`() = runBlocking {
        val bluetooth = BluetoothAdapter.getDefaultAdapter()
        val byName = bluetooth.getRemoteDevice("00:11:22:33:44:66").also { shadowOf(it).setName("Yezdi Adventure") }
        val byService = bluetooth.getRemoteDevice("00:11:22:33:44:77").also {
            shadowOf(it).setName("OBDII")
            shadowOf(it).setUuids(arrayOf(ParcelUuid(BikeUuids.of(0x8100))))
        }
        for (device in listOf(byName, byService)) {
            for (ble in listOf(false, true)) {
                val diag = DiagLog()
                val m = ObdManager(context, scope, diag)
                m.connect(device, ble)
                val state = m.state.await { it is ObdState.Failed } as ObdState.Failed
                assertEquals(
                    "That's the bike itself, not an OBD adapter, so nothing was sent to it. Choose the small adapter plugged into the bike.",
                    state.message,
                )
                assertTrue("no link was opened", diag.lines().none { "Connecting over" in it })
                assertTrue(shadowOf(device).bluetoothGatts.isEmpty())
            }
        }
    }

    @Test fun `an ignition turned off is noticed even when nothing is asked on most turns`() = runBlocking {
        // Only the engine temperature (PID 05) is shared, so four turns in five ask nothing.
        manager.connectTo(Adapter(FakeElm.canBike + mapOf("0100" to "41 00 08 00 00 00", "0105" to "NO DATA")))
        manager.live.await { it?.stale == true }
        Unit
    }

    @Test fun `the saved result is put away once connected`() = runBlocking {
        readOnce()
        var atConnected: FaultCodes? = null
        scope.launch(Dispatchers.Unconfined) {
            manager.state.first { it is ObdState.Connected }
            atConnected = manager.faultCodes.value
        }
        manager.connectTo(Adapter())
        manager.state.await { it is ObdState.Connected }
        manager.disconnect()
        assertEquals(FaultCodes.NotRead, atConnected)
    }

    @Test fun `engine speed is read far more often than the throttle`() = runBlocking {
        val enough = CompletableDeferred<Unit>()
        var rpmRequests = 0
        val adapter = Adapter(before = { if (it == "010C" && ++rpmRequests == 12) enough.complete(Unit) })
        manager.connectTo(adapter)
        withTimeout(10_000) { enough.await() }
        manager.disconnect()
        withTimeout(10_000) { adapter.closed.await() }
        val rpm = adapter.fake.sent.count { it == "010C" }
        val throttle = adapter.fake.sent.count { it == "0111" }
        assertTrue("$rpm x 010C, $throttle x 0111", rpm >= 10 && throttle > 0 && rpm >= 3 * throttle)
        assertNull(manager.live.value)
    }

    @Test fun `cancelling lets go of a classic adapter at once`() = runBlocking {
        val device = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:88")
        val transport = ClassicElmTransport.connect(device)
        val job = scope.launch { transport.request("0100", 6_000) }
        delay(300)
        val start = System.currentTimeMillis()
        job.cancelAndJoin()
        val took = System.currentTimeMillis() - start
        transport.close()
        assertTrue("let go after $took ms", took < 500)
    }

    @Test fun `the saved name is used when Android no longer knows it`() = runBlocking {
        context.getSharedPreferences("obd", Context.MODE_PRIVATE).edit()
            .putString("address", "00:11:22:33:44:99").putString("name", "OBDLink CX").putBoolean("ble", true).commit()
        val seen = CompletableDeferred<ObdState.Connecting>()
        scope.launch(Dispatchers.Unconfined) { manager.state.collect { if (it is ObdState.Connecting) seen.complete(it) } }
        manager.reconnect()
        assertEquals("OBDLink CX", withTimeout(10_000) { seen.await() }.adapterName)
        manager.disconnect()
    }

    @Test fun `no fault codes is forgotten when the link is lost after the bike reported a fault`() = runBlocking {
        readOnce(noCodes)
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        manager.connectTo(
            Adapter(unreadableFault, before = {
                if (it == "03") { asked.complete(Unit); answer.await(); throw ObdException("The adapter disconnected.") }
            }),
        )
        withTimeout(10_000) { asked.await() }
        manager.disconnect()
        answer.complete(Unit)
        withTimeout(10_000) { scope.coroutineContext.job.children.forEach { it.join() } }
        assertEquals(FaultCodes.NotRead, manager.faultCodes.value)
        assertEquals(FaultCodes.NotRead, ObdManager(context, scope, DiagLog()).faultCodes.value)
    }
}

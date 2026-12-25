package com.yezdiconnect.app.obd

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.diag.DiagLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The real manager and a simulated bike, second by second, in virtual time. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ObdManagerOverTimeTest {

    private val bike = SimBike()

    private suspend fun TestScope.connect(adapter: ElmTransport = bike): ObdManager {
        val manager = ObdManager(ApplicationProvider.getApplicationContext(), backgroundScope, DiagLog())
        manager.connectTo(adapter)
        delay(5_000)
        return manager
    }

    private fun ObdManager.connectTo(adapter: ElmTransport) = start("OBDII", "00:11:22:33:44:55", true) { adapter }

    private val ObdManager.shown get() = (faultCodes.value as? FaultCodes.Read)?.codes?.map { it.code }
    private val reads get() = bike.sent.count { it == "03" }

    // --- fault codes ---

    @Test fun `a light that comes on during the ride is found once the engine is off`() = runTest {
        bike.ride()
        val manager = connect()
        assertEquals(emptyList<String>(), manager.shown)
        bike.lightOn()
        delay(10_000)
        assertEquals("not asked while the engine runs", 1, reads)
        bike.stop()
        delay(3_000)
        assertEquals(listOf("P0301"), manager.shown)
        delay(30_000)
        assertEquals("one more read is enough", 2, reads)
    }

    @Test fun `codes are read again when the ignition comes back`() = runTest {
        val manager = connect()
        bike.ignition = false
        delay(10_000)
        assertEquals("not asked while the bike is silent", 1, reads)
        bike.lightOn()
        bike.ignition = true
        delay(5_000)
        assertEquals(listOf("P0301"), manager.shown)
        assertEquals(2, reads)
    }

    @Test fun `codes are read once while the engine stays off`() = runTest {
        connect()
        delay(60_000)
        assertEquals(1, reads)
    }

    @Test fun `codes are read once while the engine keeps running`() = runTest {
        bike.ride()
        connect()
        delay(60_000)
        assertEquals(1, reads)
    }

    /** Some engine computers stay awake for a moment after the key is turned off, and die in the middle of the read. */
    private fun SimBike.stopAndFallAsleep() { stop(); status = "NO DATA"; codes = "NO DATA" }

    @Test fun `an automatic read that fails leaves the faults on screen`() = runTest {
        bike.ride()
        bike.lightOn()
        val manager = connect()
        val before = manager.faultCodes.value
        assertEquals(listOf("P0301"), manager.shown)
        bike.stopAndFallAsleep()
        delay(5_000)
        assertEquals(2, reads)
        assertSame("the same faults with their old date", before, manager.faultCodes.value)
        manager.readFaultCodes()
        delay(5_000)
        assertTrue("the button shows that it failed", manager.faultCodes.value is FaultCodes.Failed)
    }

    @Test fun `an old none does not come back when an automatic read fails`() = runTest {
        bike.ride()
        val manager = connect()
        assertEquals(emptyList<String>(), manager.shown)
        bike.stopAndFallAsleep()
        delay(5_000)
        assertTrue("${manager.faultCodes.value}", manager.faultCodes.value is FaultCodes.Failed)
    }

    @Test fun `the old result is gone before the screen can see that the engine is off`() = runTest {
        bike.ride()
        val manager = connect()
        val seen = mutableListOf<FaultCodes>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            manager.live.first { !BikeCheck.isRunning(it) }
            seen += manager.faultCodes.value
        }
        bike.stop()
        delay(5_000)
        assertEquals(listOf<FaultCodes>(FaultCodes.Reading), seen)
    }

    // --- an adapter that doesn't answer ---

    @Test fun `the readings are old as soon as a reply is missing`() = runTest {
        bike.ride()
        val manager = connect()
        assertFalse(manager.live.value!!.stale)
        bike.silent = true
        delay(2_500)
        assertTrue("62 km/h must not stay on screen", manager.live.value!!.stale)
        assertNull(manager.live.value!!.fuelRate)
        delay(9_500)
        assertTrue("${manager.state.value}", manager.state.value is ObdState.Failed)
    }

    @Test fun `one late reply only interrupts the readings`() = runTest {
        bike.ride()
        val manager = connect()
        bike.silent = true
        delay(1_000)
        bike.silent = false
        assertNotNull("marked as old", withTimeoutOrNull(2_000) { manager.live.first { it!!.stale } })
        delay(1_500)
        assertFalse("fresh again after the next turn", manager.live.value!!.stale)
        assertTrue(manager.state.value is ObdState.Connected)
    }

    @Test fun `a connection that was replaced can't mark the new one's readings`() = runTest {
        val timeout = CompletableDeferred<Unit>()
        val hanging = object : ElmTransport by bike {
            // Like a blocking read, it doesn't notice that its connection was cancelled.
            override suspend fun request(command: String, timeoutMs: Long): String {
                if (command != "010C") return bike.request(command, timeoutMs)
                withContext(NonCancellable) { timeout.await() }
                throw ObdTimeoutException("late")
            }
        }
        val manager = connect(hanging)
        manager.connectTo(SimBike().apply { ride() })
        delay(5_000)
        val stale = mutableSetOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { manager.live.collect { stale += it!!.stale } }
        timeout.complete(Unit)
        delay(1_000)
        assertEquals("always fresh", setOf(false), stale)
    }
}

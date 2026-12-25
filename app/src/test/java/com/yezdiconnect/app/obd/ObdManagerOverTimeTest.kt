package com.yezdiconnect.app.obd

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.diag.DiagLog
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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

    private suspend fun TestScope.connect(): ObdManager {
        val manager = ObdManager(ApplicationProvider.getApplicationContext(), backgroundScope, DiagLog())
        manager.start("OBDII", "00:11:22:33:44:55", true) { bike }
        delay(5_000)
        return manager
    }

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
}

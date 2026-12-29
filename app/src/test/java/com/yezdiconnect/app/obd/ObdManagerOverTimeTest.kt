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

    @Test fun `a light that comes on while the engine runs is found within seconds`() = runTest {
        bike.ride()
        val manager = connect()
        assertEquals(emptyList<String>(), manager.shown)
        bike.lightOn()
        delay(4_000)
        assertEquals(listOf("P0301"), manager.shown)
        assertTrue("the engine still runs", BikeCheck.isRunning(manager.live.value))
        delay(30_000)
        assertEquals("one more read is enough", 2, reads)
        bike.stop() // pending codes don't show in the light, so they are still asked for once the engine is off
        delay(3_000)
        assertEquals(3, reads)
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

    // --- one reading that stops ---

    /** A bike that answers everything, except that the speed gets NO DATA [misses] times. */
    private class SpeedGone(val bike: SimBike) : ElmTransport by bike {
        var misses = 0
        override suspend fun request(command: String, timeoutMs: Long): String {
            if (command != "010D" || misses == 0) return bike.request(command, timeoutMs)
            misses--
            delay(200)
            return "NO DATA\r\r>"
        }
    }

    @Test fun `a speed the bike no longer gives leaves the screen to the GPS`() = runTest {
        bike.ride()
        val adapter = SpeedGone(bike)
        val manager = connect(adapter)
        adapter.misses = Int.MAX_VALUE
        delay(3_000)
        assertEquals(20.0, BikeCheck.speed(manager.live.value, 20.0)!!, 0.0)
        assertFalse(manager.live.value!!.stale)
        assertEquals(4_200.0, BikeCheck.fresh(manager.live.value, ObdPid.RPM)!!, 0.0)
        val litres = manager.live.value!!.tripLitres
        delay(10_000)
        assertEquals("fuel without a distance would spoil the trip's km per litre", litres, manager.live.value!!.tripLitres, 0.0)
    }

    @Test fun `one or two missed speeds change nothing`() = runTest {
        bike.ride()
        val adapter = SpeedGone(bike)
        val manager = connect(adapter)
        val seen = mutableSetOf<Double?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { manager.live.collect { seen += it?.values?.get(ObdPid.SPEED) } }
        repeat(3) {
            adapter.misses = 2
            delay(3_000)
        }
        assertEquals(setOf<Double?>(62.0), seen)
    }

    @Test fun `with the ignition off the last readings stay, marked old`() = runTest {
        bike.ride()
        val manager = connect()
        bike.ignition = false
        delay(30_000)
        val live = manager.live.value!!
        assertTrue(live.stale)
        assertEquals(62.0, live.values[ObdPid.SPEED]!!, 0.0)
        assertEquals(4_200.0, live.values[ObdPid.RPM]!!, 0.0)
    }

    // --- a bike that goes quiet ---

    /** With the ignition off it searches for longer than the app waits, and any character stops it. */
    private class SearchingAdapter(val bike: SimBike) : ElmTransport by bike {
        private var searching = false
        override suspend fun request(command: String, timeoutMs: Long): String {
            if (!bike.ignition && !command.startsWith("AT")) {
                searching = true
                delay(timeoutMs)
                throw ObdTimeoutException("searching")
            }
            if (searching) { searching = false; delay(30); return "STOPPED\r\r>" }
            return bike.request(command, timeoutMs)
        }
    }

    @Test fun `an adapter that still answers is not called silent`() = runTest {
        bike.ride()
        val manager = connect(SearchingAdapter(bike))
        bike.ignition = false
        delay(30_000)
        assertEquals(
            "The bike stopped answering. Turn the ignition on, then tap Try again.",
            (manager.state.value as ObdState.Failed).message,
        )
    }

    // --- an old "no fault codes" after the bike reported a fault ---

    private fun FaultCodes.saysNone() = this is FaultCodes.Read && codes.isEmpty()
    private fun savedResult() = ObdManager(ApplicationProvider.getApplicationContext(), kotlinx.coroutines.MainScope(), DiagLog()).faultCodes.value

    @Test fun `no fault codes is forgotten when the adapter falls silent while reading a new fault`() = runTest {
        bike.ride()
        var falls = false
        val manager = connect(object : ElmTransport by bike {
            override suspend fun request(command: String, timeoutMs: Long): String {
                if (falls && command == "03") bike.silent = true
                return bike.request(command, timeoutMs)
            }
        })
        assertEquals(emptyList<String>(), manager.shown)
        falls = true
        bike.lightOn()
        delay(30_000)
        assertTrue("${manager.state.value}", manager.state.value is ObdState.Failed)
        assertFalse("${manager.faultCodes.value}", manager.faultCodes.value.saysNone())
        assertFalse(savedResult().saysNone())
    }

    /** The light comes on right after a first check that found nothing. */
    private fun lightsAfterTheFirstCheck(codes: String = "43 01 03 01") = object : ElmTransport by bike {
        private var done = false
        override suspend fun request(command: String, timeoutMs: Long): String {
            val reply = bike.request(command, timeoutMs)
            if (command == "07" && !done) { done = true; bike.lightOn(); bike.codes = codes }
            return reply
        }
    }

    @Test fun `a light already on at the first status is read once more`() = runTest {
        bike.ride()
        val manager = connect(lightsAfterTheFirstCheck())
        delay(30_000)
        assertEquals(listOf("P0301"), manager.shown)
        assertEquals(2, reads)
    }

    @Test fun `a light whose code can't be read is not asked about again and again`() = runTest {
        bike.ride()
        val manager = connect(lightsAfterTheFirstCheck(codes = "43 00"))
        delay(30_000)
        assertTrue("${manager.faultCodes.value}", manager.faultCodes.value is FaultCodes.Failed)
        assertEquals(2, reads)
    }

    /** A clean check yesterday, then a connection on which the bike's answers go wrong. */
    private suspend fun TestScope.afterACleanCheck(adapter: ElmTransport) {
        connect().disconnect()
        assertTrue(savedResult().saysNone())
        val manager = connect(adapter)
        delay(30_000)
        manager.disconnect()
        assertFalse("${manager.faultCodes.value}", manager.faultCodes.value.saysNone())
        assertFalse(savedResult().saysNone())
    }

    @Test fun `no fault codes is forgotten when the first read fails and the bike then reports the light`() = runTest {
        var firstRead = true
        afterACleanCheck(object : ElmTransport by bike {
            override suspend fun request(command: String, timeoutMs: Long): String {
                // The first read of the day gets nothing; the light is on from then.
                if (firstRead && command in listOf("0101", "03", "07")) {
                    if (command == "07") { firstRead = false; bike.lightOn() }
                    return "NO DATA\r\r>"
                }
                return bike.request(command, timeoutMs)
            }
        })
    }

    @Test fun `no fault codes is forgotten when the adapter falls silent right after the light is reported`() = runTest {
        var on = false
        afterACleanCheck(object : ElmTransport by bike {
            override suspend fun request(command: String, timeoutMs: Long): String {
                val reply = bike.request(command, timeoutMs)
                if (command == "07" && !on) { on = true; bike.lightOn() }
                else if (on && command == "0101" && "81" in reply) bike.silent = true
                return reply
            }
        })
    }
}

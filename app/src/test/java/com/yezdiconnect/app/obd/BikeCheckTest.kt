package com.yezdiconnect.app.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BikeCheckTest {

    private fun live(
        rpm: Double? = null, speed: Double? = null, celsius: Double? = null, volts: Double? = null, stale: Boolean = false,
    ) = ObdLive(
        values = buildMap {
            rpm?.let { put(ObdPid.RPM, it) }
            speed?.let { put(ObdPid.SPEED, it) }
            celsius?.let { put(ObdPid.COOLANT_TEMP, it) }
        },
        batteryVolts = volts, fuelRate = null, tripKm = 0.0, tripLitres = 0.0, stale = stale,
    )

    private fun read(vararg codes: Dtc) = FaultCodes.Read(codes.toList(), at = 1_794_000_000_000L)

    private val stored = Dtc("P0133")
    private val pending = Dtc("P0301", pending = true)
    private val notReadYet = listOf(FaultCodes.Reading, FaultCodes.Failed("No answer."), FaultCodes.NotRead)

    // --- the limits ---

    @Test fun `a reading sits on its scale from 0 to 1 and never leaves it`() {
        assertEquals(listOf(0f, 0f, 0.5f, 1f, 1f), listOf(-40.0, 20.0, 75.0, 130.0, 200.0).map(BikeCheck.engineScale::at))
        assertEquals(listOf(0f, 0.25f, 0.5f, 1f), listOf(11.0, 12.0, 13.0, 15.0).map(BikeCheck.batteryScale(running = false)::at))
        assertEquals(listOf(0f, 0.25f, 0.5f, 1f), listOf(12.0, 13.0, 14.0, 16.0).map(BikeCheck.batteryScale(running = true)::at))
    }

    @Test fun `engine temperature on both sides of every limit`() {
        val expected = mapOf(
            59.0 to Level.Low, 60.0 to Level.Normal,
            109.0 to Level.Normal, 110.0 to Level.High,
            117.0 to Level.High, 118.0 to Level.TooHigh,
        )
        assertEquals(expected, expected.mapValues { BikeCheck.engine(it.key) })
    }

    @Test fun `battery with the engine off on both sides of every limit`() {
        val expected = mapOf(11.9 to Level.Low, 12.0 to Level.Normal, 15.0 to Level.Normal, 15.1 to Level.High)
        assertEquals(expected, expected.mapValues { BikeCheck.battery(it.key, running = false) })
    }

    @Test fun `battery with the engine running on both sides of every limit`() {
        val expected = mapOf(12.9 to Level.Low, 13.0 to Level.Normal, 15.0 to Level.Normal, 15.1 to Level.High)
        assertEquals(expected, expected.mapValues { BikeCheck.battery(it.key, running = true) })
    }

    @Test fun `the engine runs only when a fresh reading says it turns`() {
        assertTrue(BikeCheck.isRunning(live(rpm = 1_400.0)))
        assertFalse(BikeCheck.isRunning(live(rpm = 0.0)))
        assertFalse(BikeCheck.isRunning(live(rpm = 1_400.0, stale = true)))
        assertFalse(BikeCheck.isRunning(live(volts = 12.6)))
        assertFalse(BikeCheck.isRunning(null))
    }

    // --- the verdict: every case also has all the problems that rank below it ---

    @Test fun `an engine that is too hot comes first`() {
        assertEquals(Verdict.EngineTooHot, BikeCheck.verdict(live(rpm = 1_400.0, celsius = 118.0, volts = 11.0), read(stored, pending)))
    }

    @Test fun `then stored codes, without counting the pending ones`() {
        val live = live(rpm = 1_400.0, celsius = 110.0, volts = 11.0)
        assertEquals(Verdict.Faults(2), BikeCheck.verdict(live, read(stored, pending, Dtc("P0562"))))
        assertEquals(Verdict.Faults(1), BikeCheck.verdict(live(celsius = 125.0, volts = 11.0, stale = true), read(stored, pending)))
    }

    @Test fun `then a hot engine`() {
        val live = live(rpm = 1_400.0, celsius = 110.0, volts = 11.0)
        (notReadYet + read(pending)).forEach { assertEquals(Verdict.EngineHot, BikeCheck.verdict(live, it)) }
    }

    @Test fun `then the battery`() {
        (notReadYet + read(pending)).forEach {
            assertEquals(Verdict.Battery(Level.Low, running = true), BikeCheck.verdict(live(rpm = 1_400.0, volts = 12.9), it))
            assertEquals(Verdict.Battery(Level.High, running = true), BikeCheck.verdict(live(rpm = 1_400.0, volts = 15.1), it))
            assertEquals(Verdict.Battery(Level.Low, running = false), BikeCheck.verdict(live(rpm = 1_400.0, volts = 11.9, stale = true), it))
        }
    }

    @Test fun `then faults the bike is only watching`() {
        assertEquals(Verdict.Watching(1), BikeCheck.verdict(live(volts = 12.6, stale = true), read(pending)))
    }

    @Test fun `then a bike that stopped answering`() {
        (notReadYet + read()).forEach { assertEquals(Verdict.NoAnswer, BikeCheck.verdict(live(volts = 12.6, stale = true), it)) }
    }

    @Test fun `fine only when the codes were really read and there are none`() {
        val healthy = live(rpm = 1_400.0, celsius = 86.0, volts = 13.8)
        assertEquals(Verdict.Checking, BikeCheck.verdict(healthy, FaultCodes.Reading))
        assertEquals(Verdict.CheckFailed("No answer."), BikeCheck.verdict(healthy, FaultCodes.Failed("No answer.")))
        assertEquals(Verdict.NotChecked, BikeCheck.verdict(healthy, FaultCodes.NotRead))
        assertEquals(Verdict.Fine, BikeCheck.verdict(healthy, read()))
    }

    @Test fun `no readings at all is only fine for the last saved check`() {
        assertEquals(Verdict.Fine, BikeCheck.verdict(live = null, read()))
        assertEquals(Verdict.Faults(1), BikeCheck.verdict(live = null, read(stored)))
        assertEquals(Verdict.Watching(1), BikeCheck.verdict(live = null, read(pending)))
    }

    @Test fun `old engine temperatures are not judged`() {
        listOf(112.0, 125.0).forEach {
            val old = live(rpm = 1_400.0, celsius = it, volts = 12.6, stale = true)
            assertEquals(Verdict.NoAnswer, BikeCheck.verdict(old, read()))
            assertEquals(Verdict.NoAnswer, BikeCheck.ridingWarning(old, batteryLasts = true))
        }
    }

    @Test fun `a cold engine and an unknown battery are no problem`() {
        val live = live(rpm = 1_400.0, celsius = 20.0, volts = null)
        assertEquals(Verdict.Fine, BikeCheck.verdict(live, read()))
        assertNull(BikeCheck.ridingWarning(live, batteryLasts = true))
    }

    // --- while riding ---

    @Test fun `one riding warning, the most urgent first`() {
        fun warning(live: ObdLive?) = BikeCheck.ridingWarning(live, batteryLasts = true)
        assertEquals(Verdict.EngineTooHot, warning(live(rpm = 4_000.0, celsius = 118.0, volts = 12.9)))
        assertEquals(Verdict.EngineHot, warning(live(rpm = 4_000.0, celsius = 110.0, volts = 12.9)))
        assertEquals(Verdict.Battery(Level.Low, running = true), warning(live(rpm = 4_000.0, celsius = 86.0, volts = 12.9)))
        assertEquals(Verdict.Battery(Level.Low, running = false), warning(live(volts = 11.9, stale = true)))
        assertEquals(Verdict.NoAnswer, warning(live(volts = 12.6, stale = true)))
        assertNull(warning(live(rpm = 4_000.0, celsius = 86.0, volts = 13.8)))
        assertNull(warning(null))
    }

    @Test fun `a battery problem that has not lasted yet gives way to the next warning`() {
        fun warning(live: ObdLive?) = BikeCheck.ridingWarning(live, batteryLasts = false)
        assertEquals(Verdict.EngineHot, warning(live(rpm = 4_000.0, celsius = 110.0, volts = 12.9)))
        assertNull(warning(live(rpm = 4_000.0, celsius = 86.0, volts = 12.9)))
        assertNull(warning(live(rpm = 4_000.0, celsius = 86.0, volts = 15.1)))
        assertEquals(Verdict.NoAnswer, warning(live(volts = 11.9, stale = true)))
    }

    @Test fun `riding means recording, or a bike that turns or moves right now`() {
        assertTrue(BikeCheck.isRiding(null, recording = true))
        assertTrue(BikeCheck.isRiding(live(rpm = 1_400.0, speed = 0.0), recording = false))
        assertTrue(BikeCheck.isRiding(live(rpm = 0.0, speed = 20.0), recording = false))
        assertFalse(BikeCheck.isRiding(live(rpm = 0.0, speed = 0.0), recording = false))
        assertFalse(BikeCheck.isRiding(live(rpm = 4_000.0, speed = 60.0, stale = true), recording = false))
        assertTrue(BikeCheck.isRiding(live(rpm = 4_000.0, speed = 60.0, stale = true), recording = true))
        assertFalse(BikeCheck.isRiding(null, recording = false))
    }

    @Test fun `speed comes from the adapter while it is fresh, otherwise from GPS`() {
        assertEquals(62.0, BikeCheck.speed(live(speed = 62.0), gpsKmh = 58.0)!!, 0.0)
        assertEquals(0.0, BikeCheck.speed(live(speed = 0.0), gpsKmh = 3.0)!!, 0.0)
        assertEquals(58.0, BikeCheck.speed(live(speed = 62.0, stale = true), gpsKmh = 58.0)!!, 0.0)
        assertEquals(58.0, BikeCheck.speed(live(rpm = 4_000.0), gpsKmh = 58.0)!!, 0.0)
        assertNull(BikeCheck.speed(live(speed = 62.0, stale = true), gpsKmh = null))
        assertNull(BikeCheck.speed(null, null))
    }
}

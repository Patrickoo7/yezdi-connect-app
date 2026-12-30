package com.yezdiconnect.app.dash

import com.yezdiconnect.app.protocol.BikeUuids.FUEL_AND_GEAR
import com.yezdiconnect.app.protocol.BikeUuids.LAMPS
import com.yezdiconnect.app.protocol.BikeUuids.ODOMETER
import com.yezdiconnect.app.protocol.BikeUuids.RANGE
import com.yezdiconnect.app.protocol.BikeUuids.REVS
import com.yezdiconnect.app.protocol.BikeUuids.SPEED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** The messages are from the rider's own recording. They have two bytes. What follows those is only known from other bikes of the maker. */
class BikeLiveTest {
    private var now = 0L

    private fun bytes(hex: String) = hex.split(' ').map { it.toInt(16) }

    private fun BikeLive.message(address: UUID, hex: String) = with(address, bytes(hex), whole = false, now)
    private fun BikeLive.read(address: UUID, hex: String) = with(address, bytes(hex), whole = true, now)

    private val known = BikeLive().read(FUEL_AND_GEAR, "05 03 01").read(ODOMETER, "00 3E 8D 00").read(LAMPS, "00 01 00 00 00 7E").read(RANGE, "16 00 70")

    @Test fun `speed and revs of the recorded ride`() {
        val live = BikeLive().message(SPEED, "1B 00").message(REVS, "0E C5")
        assertEquals(27, live.speedKmh)
        assertEquals(3_781, live.rpm)
        assertEquals(50, live.message(SPEED, "32 00").speedKmh)
        assertEquals("standing still is a speed", 0, live.message(SPEED, "00 00").speedKmh)
        assertNull(BikeLive().speedKmh)
        assertNull(BikeLive().rpm)
    }

    @Test fun `fuel, range, average, odometer, battery and lamps`() {
        assertEquals(5, known.fuelBars)
        assertEquals(112, known.rangeKm)
        assertEquals(22, known.kmPerLitre)
        assertEquals(1_601.3, known.odometerKm!!, 0.001)
        assertEquals(12.6, known.volts!!, 0.001)
        assertEquals(listOf(Lamp.Engine), known.lamps)
        assertEquals(listOf(Lamp.Battery, Lamp.Engine, Lamp.Fuel, Lamp.Abs, Lamp.Heat), known.read(LAMPS, "01 01 01 01 01 7E").lamps)
        assertNull("the bike doesn't know it either", known.read(RANGE, "16 0F FF").rangeKm)
        assertNull("a battery without any voltage sends nothing", known.read(LAMPS, "00 01 00 00 00 00").volts)
        assertEquals("anything but 0 and 1 is no lamp", listOf(Lamp.Engine), known.read(LAMPS, "02 01 00 00 04 EC").lamps)
    }

    @Test fun `for the first 100 seconds a read gives only zeros, and those mean nothing`() {
        val live = BikeLive().read(FUEL_AND_GEAR, "00 00 00").read(ODOMETER, "00 00 00 00").read(LAMPS, "00 00 00 00 00 00").read(RANGE, "00 00 00")
        assertEquals(listOf(null, null, null, null, null, null), listOf(live.fuelBars, live.rangeKm, live.kmPerLitre, live.odometerKm, live.volts, live.lamps))
        assertEquals("a value that was there is better than zeros", 5, known.read(FUEL_AND_GEAR, "00 00 00").fuelBars)
        assertEquals("an empty tank is not all zeros", 0, known.read(FUEL_AND_GEAR, "00 00 01").fuelBars)
    }

    @Test fun `a message tells only the beginning, so the rest holds only as long as that stays`() {
        assertEquals(1_601.3, known.message(ODOMETER, "00 3E").odometerKm!!, 0.001)
        assertNull(known.message(ODOMETER, "00 3F").odometerKm)
        assertEquals(5, BikeLive().message(FUEL_AND_GEAR, "05 02").fuelBars)
        assertEquals("a new average says nothing about the range", 112, known.message(RANGE, "17 00").rangeKm)
        assertNull(known.message(RANGE, "17 01").rangeKm)
    }

    @Test fun `each lamp stands alone, so a message about two of them leaves the others as they were`() {
        val hot = known.read(LAMPS, "00 00 00 00 01 7E").message(LAMPS, "00 01")
        assertEquals(listOf(Lamp.Engine, Lamp.Heat), hot.lamps)
        assertEquals(12.6, hot.volts!!, 0.001)
        assertTrue(hot.allLampsKnown)
        val twoOnly = BikeLive().message(LAMPS, "00 00")
        assertEquals(emptyList<Lamp>(), twoOnly.lamps)
        assertFalse("three of them may be on", twoOnly.allLampsKnown)
        assertFalse("nobody knows what 2 means", known.read(LAMPS, "00 00 00 02 00 7E").allLampsKnown)
    }

    @Test fun `the gear counts only once the bike has shown that it reports it at once`() {
        var live = BikeLive()
        // The recording: a new one only every 100 seconds. That would be wrong most of the time.
        for ((second, gear) in listOf(1 to 0, 101 to 0, 201 to 1, 301 to 2, 401 to 3)) {
            now = second * 1_000L
            // The answer to a question can come after the message that is newer. Such a back and forth proves nothing.
            val before = live[FUEL_AND_GEAR]?.get(1) ?: 0
            live = live.message(FUEL_AND_GEAR, "05 0$gear").read(FUEL_AND_GEAR, "05 0$before 01").message(FUEL_AND_GEAR, "05 0$gear").read(FUEL_AND_GEAR, "05 0$gear 01")
            assertNull("after $second s", live.gear)
            assertFalse(live.tellsGear)
        }
        // Riding off, on a bike that answers at once.
        live = BikeLive()
        for ((second, gear, shown) in listOf(Triple(1, 0, null), Triple(60, 1, null), Triple(64, 2, 2), Triple(70, 3, 3), Triple(900, 4, 4), Triple(901, 0, 0))) {
            now = second * 1_000L
            live = live.read(FUEL_AND_GEAR, "05 0$gear 01")
            assertEquals("after $second s", shown, live.gear)
        }
    }

    @Test fun `a proven gear is unknown again after three seconds without news, but its row stays`() {
        var live = BikeLive()
        for ((second, gear) in listOf(1 to 1, 5 to 2, 9 to 3)) {
            now = second * 1_000L
            live = live.message(SPEED, "1B 00").read(FUEL_AND_GEAR, "05 0$gear 01")
        }
        assertEquals(3, live.aged(12_000).gear)
        now = 12_500
        val silentAboutGear = live.message(SPEED, "1C 00").aged(12_500)
        assertNull(silentAboutGear.gear)
        assertTrue(silentAboutGear.tellsGear)
        assertFalse("speed still comes", silentAboutGear.stale)
        assertEquals(4, silentAboutGear.read(FUEL_AND_GEAR, "05 04 01").gear)
    }

    @Test fun `three seconds without a message make the numbers old`() {
        val live = BikeLive().message(SPEED, "1B 00")
        assertFalse(live.aged(3_000).stale)
        assertTrue(live.aged(3_001).stale)
        now = 9_000
        assertTrue("a read proves little: the values may be old ones", live.aged(8_000).read(RANGE, "16 00 70").stale)
        assertFalse(live.aged(8_000).message(SPEED, "1C 00").stale)
    }

    @Test fun `all of it in one line, for the diagnostics and the picture of the dash`() {
        assertEquals("27 km/h, - rpm, gear 3 (may be old), fuel 5, 22 km/l, range 112 km, odometer 1601.3 km, 12.6 V, lamps: Engine", known.message(SPEED, "1B 00").toString())
        assertEquals("- km/h, - rpm, gear - (may be old), fuel -, - km/l, range - km, odometer - km, - V, lamps: -", BikeLive().toString())
        assertTrue("an old speed next to a new one from GPS would look wrong", known.message(SPEED, "1B 00").aged(9_000).toString().startsWith("silent, 27 km/h"))
    }
}

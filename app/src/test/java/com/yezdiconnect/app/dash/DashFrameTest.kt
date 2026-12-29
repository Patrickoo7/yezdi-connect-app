package com.yezdiconnect.app.dash

import com.yezdiconnect.app.ble.GattText
import org.junit.Assert.assertEquals
import org.junit.Test

class DashFrameTest {
    private fun sent(arrow: Int, toTurn: Int, remaining: Int) =
        DashFrame(arrow, toTurn, remaining).messages().map { (id, value) -> "${id.toString().takeLast(4)}: ${GattText.hex(value)}" }

    /** From the Bluetooth log of a ride with the official app, next to photos of the dash. */
    @Test fun `the messages are the same as the official app's`() {
        assertEquals("left, 10 m, 8.5 km", listOf("8210: 05", "8220: 0A 00", "8230: 08 00 05"), sent(5, 10, 8_500))
        assertEquals("slight left, 5.6 km, 7.0 km", listOf("8210: 0D", "8220: 3A 16", "8230: 07 00 00"), sent(13, 5_690, 7_000))
        assertEquals("slight left, 650 m, 2.0 km", listOf("8210: 0D", "8220: 8A 02", "8230: 02 00 00"), sent(13, 650, 2_000))
        assertEquals("straight, 10 m, 0.5 km", listOf("8210: 01", "8220: 0A 00", "8230: 00 00 05"), sent(1, 10, 500))
    }

    @Test fun `a turn too far away for two bytes stays at the largest distance`() {
        assertEquals("8220: FF FF", sent(1, 120_000, 1_234_000)[1])
        assertEquals("1,234 km fit", "8230: D2 04 00", sent(1, 120_000, 1_234_000)[2])
    }

    @Test fun `less than a tenth is cut, as on the dash`() {
        assertEquals("8230: 00 00 09", sent(1, 0, 950)[2])
        assertEquals("8230: 01 00 09", sent(1, 0, 1_999)[2])
    }
}

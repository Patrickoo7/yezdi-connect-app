package com.yezdiconnect.app.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GattTextTest {
    @Test fun `authentication failures mean pairing is needed`() {
        for (code in listOf(5, 15, 137)) assertTrue("$code", GattText.needsPairing(code))
        assertFalse(GattText.needsPairing(133))
        assertEquals("authentication failed (pairing needed)", GattText.status(137))
    }
}

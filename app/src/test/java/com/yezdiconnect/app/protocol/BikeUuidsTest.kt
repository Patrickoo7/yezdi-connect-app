package com.yezdiconnect.app.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class BikeUuidsTest {
    @Test fun `addresses as the bike lists them`() {
        assertEquals(UUID.fromString("d6328aea-d630-4a83-b51b-1da8e8da8210"), BikeUuids.ARROW)
        assertEquals(UUID.fromString("d6328aea-d630-4a83-b51b-1da8e8da9100"), BikeUuids.of(0x9100))
    }

    @Test fun `recognises the vendor family`() {
        assertTrue(BikeUuids.isBikeUuid(UUID.fromString("D6328AEA-D630-4A83-B51B-1DA8E8DA8410")))
        assertTrue("the bike's other range too", BikeUuids.isBikeUuid(UUID.fromString("d6328aea-d630-4a83-b51b-1da8e8da9300")))
        assertFalse(BikeUuids.isBikeUuid(UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")))
    }
}

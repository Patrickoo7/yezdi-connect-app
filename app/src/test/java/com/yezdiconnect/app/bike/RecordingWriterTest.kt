package com.yezdiconnect.app.bike

import com.yezdiconnect.app.protocol.BikeUuids
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RecordingWriterTest {
    private val c8410 = BikeUuids.of(0x8410)
    private val c8210 = BikeUuids.of(0x8210)

    private fun writer(lines: MutableList<String>) = RecordingWriter(start = 1_000L) { lines += it }

    @Test fun `short ids`() {
        assertEquals("8410", RecordingWriter.shortId(c8410))
        assertEquals("2902", RecordingWriter.shortId(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")))
        val other = UUID.fromString("7905f431-b5ce-4e99-a40f-4b1e122d00d0")
        assertEquals(other.toString(), RecordingWriter.shortId(other))
    }

    @Test fun `hex and text`() {
        assertEquals("41 42 00 FF  |AB..|", RecordingWriter.hexAscii(byteArrayOf(0x41, 0x42, 0x00, 0xFF.toByte())))
        assertEquals("(empty)", RecordingWriter.hexAscii(ByteArray(0)))
    }

    @Test fun `repeats are collapsed and written when the value changes`() {
        val lines = mutableListOf<String>()
        val w = writer(lines)
        w.notification(c8410, byteArrayOf(1, 2), 2_000)
        w.notification(c8410, byteArrayOf(1, 2), 2_100)
        w.notification(c8410, byteArrayOf(1, 2), 2_200)
        w.notification(c8410, byteArrayOf(1, 3), 2_300)
        assertEquals(3, lines.size)
        assertTrue(lines[0], lines[0].endsWith("NOTIFY 8410  01 02  |..|"))
        assertTrue(lines[0], lines[0].contains("+    1.000"))
        assertTrue(lines[1], lines[1].endsWith("NOTIFY 8410  (same value 2× more)"))
        assertTrue(lines[1], lines[1].contains("+    1.200"))
        assertTrue(lines[2], lines[2].endsWith("01 03  |..|"))
        assertEquals(4, w.notifications)
    }

    @Test fun `characteristics are tracked separately`() {
        val lines = mutableListOf<String>()
        val w = writer(lines)
        w.notification(c8410, byteArrayOf(1), 2_000)
        w.notification(c8210, byteArrayOf(1), 2_050) // same bytes, different characteristic → written
        assertEquals(2, lines.size)
    }

    @Test fun `markers flush pending repeats first`() {
        val lines = mutableListOf<String>()
        val w = writer(lines)
        w.notification(c8410, byteArrayOf(7), 2_000)
        w.notification(c8410, byteArrayOf(7), 2_500)
        w.marker("Engine started", 3_000)
        w.finish("Stopped by rider", 4_000)
        assertTrue(lines[1], lines[1].endsWith("(same value 1× more)"))
        assertTrue(lines[2], lines[2].endsWith("===== Engine started ====="))
        assertTrue(lines[3], lines[3].contains("END    Stopped by rider (2 notifications)"))
    }

    @Test fun `gatt table lines`() {
        val lines = mutableListOf<String>()
        val w = writer(lines)
        w.characteristic(c8410, 0x12, listOf(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")))
        assertTrue(lines[0], lines[0].contains("CHAR 8410"))
        assertTrue(lines[0], lines[0].contains("[READ|NOTIFY]"))
        assertTrue(lines[0], lines[0].endsWith("descriptors: 2902"))
    }
}

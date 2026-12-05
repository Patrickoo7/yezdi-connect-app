package com.yezdiconnect.app.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagLogTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `keeps only the newest lines`() {
        var t = 0L
        val log = DiagLog(capacity = 3, clock = { t++ })
        (1..5).forEach { log.log("OBD", "line $it") }
        assertEquals(listOf("line 3", "line 4", "line 5"), log.snapshot().map { it.message })
        assertEquals(2, log.lines(last = 2).size)
    }

    @Test fun `format has time, tag and message`() {
        val line = DiagLog.format(DiagLog.Entry(0L, "NAV", "hello"))
        assertTrue(line, line.matches(Regex("""\d\d:\d\d:\d\d\.\d{3} NAV   hello""")))
    }

    @Test fun `control characters become visible`() {
        assertEquals("41 0C 1A F8⏎⏎", DiagLog.visible("41 0C 1A F8\r\r"))
        assertEquals("a↵b", DiagLog.visible("a\r\nb"))
    }

    @Test fun `crash report is written, read back and cleared`() {
        val dir = tmp.newFolder()
        assertNull(CrashReporter.lastCrash(dir))
        CrashReporter.write(dir, "main", IllegalStateException("boom"), listOf("12:00:00.000 OBD   ATZ → OK"), 0L)
        val text = CrashReporter.lastCrash(dir)!!
        assertTrue(text.contains("IllegalStateException: boom"))
        assertTrue(text.contains("ATZ → OK"))
        CrashReporter.clear(dir)
        assertNull(CrashReporter.lastCrash(dir))
    }
}

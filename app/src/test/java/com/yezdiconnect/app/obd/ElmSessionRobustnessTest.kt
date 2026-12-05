package com.yezdiconnect.app.obd

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ElmSessionRobustnessTest {

    /** A K-line bike that only answers once fast init (protocol 5) is selected explicitly. */
    private fun kLineBike(autoTimesOut: Boolean = false) = ScriptedElm { cmd ->
        when {
            cmd == "ATZ" || cmd == "ATI" -> "ELM327 v1.5"
            cmd == "0100" && protocol == "5" -> "41 00 18 3A 80 00"
            cmd == "0100" && protocol == "0" && autoTimesOut -> throw ObdTimeoutException("timeout")
            cmd == "0100" -> "UNABLE TO CONNECT"
            cmd == "ATDPN" -> "5"
            cmd.startsWith("AT") -> "OK"
            else -> "NO DATA"
        }
    }

    @Test fun `falls back to K-line fast init when auto-detect fails`() = runBlocking {
        val elm = kLineBike()
        val progress = mutableListOf<String>()
        val info = ElmSession(elm).initialize { progress += it }
        assertEquals("ISO 14230 KWP2000 (K-line, fast init)", info.protocol)
        assertEquals(listOf("ATSP0", "ATSP5"), elm.sent.filter { it.startsWith("ATSP") })
        assertTrue(progress.toString(), progress.any { "K-line (fast init)" in it })
    }

    @Test fun `resyncs after the auto-detect times out`() = runBlocking {
        val elm = kLineBike(autoTimesOut = true)
        val info = ElmSession(elm).initialize()
        assertEquals("ISO 14230 KWP2000 (K-line, fast init)", info.protocol)
        val afterTimeout = elm.sent.drop(elm.sent.indexOf("0100") + 1)
        assertEquals("ATI", afterTimeout.first())
    }

    @Test fun `tries every bike protocol before giving up`() = runBlocking {
        val elm = ScriptedElm { cmd -> if (cmd == "0100") "UNABLE TO CONNECT" else "OK" }
        try {
            ElmSession(elm).initialize()
            fail("expected ObdException")
        } catch (e: ObdException) {
            assertTrue(e.message!!, e.message!!.contains("tried auto-detect"))
        }
        assertEquals(listOf("ATSP0", "ATSP5", "ATSP4", "ATSP3", "ATSP6", "ATSP8"), elm.sent.filter { it.startsWith("ATSP") })
    }

    @Test fun `logs the conversation, and only new errors while quiet`() = runBlocking {
        val lines = mutableListOf<String>()
        val s = ElmSession(FakeElm(FakeElm.canBike), log = { lines += it })
        s.initialize()
        assertTrue(lines.toString(), lines.any { it.startsWith("ATZ → ELM327 v1.5") })

        lines.clear()
        s.verbose = false
        s.read(ObdPid.RPM) // fine → not logged
        s.read(ObdPid.MAF) // NO DATA → logged once
        s.read(ObdPid.MAF) // same error again → not logged
        assertEquals(1, lines.size)
        assertTrue(lines[0], lines[0].startsWith("0110 → NO DATA"))
    }

    @Test fun `timeouts are reported to the logger`() = runBlocking {
        val lines = mutableListOf<String>()
        val elm = ScriptedElm { cmd -> if (cmd == "010C") throw ObdTimeoutException("The adapter didn't answer in time.") else "OK" }
        try {
            ElmSession(elm, log = { lines += it }).read(ObdPid.RPM)
            fail("expected timeout")
        } catch (e: ObdTimeoutException) {
            assertTrue(lines.single().startsWith("010C ✕"))
        }
    }
}

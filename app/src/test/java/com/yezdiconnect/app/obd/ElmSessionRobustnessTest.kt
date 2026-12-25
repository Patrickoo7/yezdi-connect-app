package com.yezdiconnect.app.obd

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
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
            assertTrue(lines.first().startsWith("010C ✕"))
        }
    }

    @Test fun `a timeout is followed by a resync before any other command`() = runBlocking {
        val elm = ScriptedElm { cmd ->
            when (cmd) {
                "03" -> throw ObdTimeoutException("timeout")
                "ATI" -> "ELM327 v1.5"
                else -> "41 01 81 07 E5 00"
            }
        }
        val s = ElmSession(elm)
        runCatching { s.readFaultCodes() }
        assertEquals("ATI", elm.sent[elm.sent.indexOf("03") + 1])
    }

    @Test fun `a missing reply is reported before the slow resync, and only then`() = runBlocking {
        val sentBefore = mutableListOf<List<String>>()
        val elm = ScriptedElm { cmd ->
            when (cmd) {
                "010C" -> throw ObdTimeoutException("timeout")
                "010D" -> throw ObdException("The adapter disconnected.")
                else -> "ELM327 v1.5"
            }
        }
        val s = ElmSession(elm, onSilence = { sentBefore += elm.sent.toList() })
        s.batteryVoltage()
        runCatching { s.read(ObdPid.SPEED) }
        runCatching { s.read(ObdPid.RPM) }
        assertEquals(listOf(listOf("ATRV", "010D", "010C")), sentBefore)
    }

    @Test fun `a command waiting its turn does not get between a timeout and the resync`() = runBlocking {
        val sent = mutableListOf<String>()
        val elm = object : ElmTransport {
            override suspend fun request(command: String, timeoutMs: Long): String {
                sent += command
                if (command == "010C") {
                    yield() // let the other caller try to get in
                    throw ObdTimeoutException("timeout")
                }
                yield()
                return "ELM327 v1.5"
            }
            override fun close() {}
        }
        val s = ElmSession(elm)
        val first = async { runCatching { s.read(ObdPid.RPM) } }
        val second = async { s.read(ObdPid.SPEED) }
        first.await()
        second.await()
        assertEquals(listOf("010C", "ATI", "010D"), sent)
    }

    @Test fun `an adapter that answers nothing at all ends the connection at once`() = runBlocking {
        val elm = ScriptedElm { throw ObdTimeoutException("timeout") }
        val e = runCatching { ElmSession(elm).read(ObdPid.RPM) }.exceptionOrNull()
        assertEquals("The adapter stopped answering. Is it still plugged in and powered?", e?.message)
        assertFalse("a lost link, not a slow reply", e is ObdTimeoutException)
        assertEquals(listOf("010C", "ATI", "ATI", "ATI"), elm.sent)
    }
}

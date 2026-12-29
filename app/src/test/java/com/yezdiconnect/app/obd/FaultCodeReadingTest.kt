package com.yezdiconnect.app.obd

import org.junit.Assert.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** "No fault codes" may only be shown when the bike itself said so. */
class FaultCodeReadingTest {

    private val fault = "41 01 81 07 E5 00" // check-engine light on, one stored code
    private val clear = "41 01 00 07 E5 00"
    private val unreadable = "The bike reports a stored fault, but the app couldn't read which one. Try again."

    private fun read(vararg overrides: Pair<String, String>): List<String> = runBlocking {
        ElmSession(FakeElm(FakeElm.canBike + overrides)).readFaultCodes().map { it.code + if (it.pending) "?" else "" }
    }

    private fun failure(vararg overrides: Pair<String, String>): String =
        assertThrows(ObdException::class.java) { read(*overrides) }.message!!

    @Test fun `codes that decode are returned whatever 0101 says, with new pending ones`() {
        for (status in listOf(fault, clear, "NO DATA")) {
            assertEquals(
                status,
                listOf("P0133", "P0301", "P0201?"),
                read("0101" to status, "07" to "47 02 01 33 02 01"),
            )
        }
    }

    @Test fun `a bike that reports zero codes gives an empty list`() {
        for (stored in listOf("43 00", "NO DATA", "CAN ERROR")) {
            assertEquals(stored, emptyList<String>(), read("0101" to clear, "03" to stored))
        }
    }

    @Test fun `a reported fault that cannot be read is not called no codes`() {
        for (stored in listOf("43 00", "NO DATA", "CAN ERROR")) {
            assertEquals(stored, unreadable, failure("0101" to fault, "03" to stored))
        }
    }

    @Test fun `a fault reported by a second computer is not ignored`() {
        assertEquals(unreadable, failure("0101" to "$clear\n$fault", "03" to "43 00"))
    }

    @Test fun `without 0101, an empty 43 frame is enough`() {
        assertEquals(emptyList<String>(), read("0101" to "NO DATA", "03" to "43 00 00 00 00 00 00"))
    }

    @Test fun `a bike that does not answer is an error, not an empty list`() {
        for (word in listOf("UNABLE TO CONNECT", "CAN ERROR", "BUS INIT: ...ERROR", "STOPPED", "?", "NO DATA")) {
            val error = ElmResponse.error(listOf(word))!!
            assertEquals(word, ElmSession.explain(error), failure("0101" to word, "03" to word))
        }
    }

    private fun timingOut(vararg silent: String, status: String = fault) = ElmSession(
        ScriptedElm { cmd ->
            when (cmd) {
                in silent -> throw ObdTimeoutException("timeout")
                "0101" -> status
                "03" -> "43 01 01 33"
                else -> "ELM327 v1.5"
            }
        },
    )

    @Test fun `stored codes are kept when pending ones time out`() = runBlocking {
        assertEquals(listOf("P0133"), timingOut("07").readFaultCodes().map { it.code })
    }

    @Test fun `silence is not an empty list`() {
        val e = assertThrows(ObdException::class.java) { runBlocking { timingOut("0101", "03", "07").readFaultCodes() } }
        assertEquals(ElmSession.explain("NO DATA"), e.message)
    }

    @Test fun `a cut-short or damaged reply is not no codes`() {
        val replies = listOf(
            "43", "43 01", "43 02", "008\n0: 43 03", "43 00\nBUFFER FULL",
            "43 00 00 00 00 00 00\n43 01 33 <DATA ERROR", "43 00\n43 01",
        )
        for (reply in replies) {
            assertThrows(reply, ObdException::class.java) { read("0101" to "NO DATA", "03" to reply) }
        }
    }

    @Test fun `the three genuine ways a bike says it has no codes`() {
        for ((status, stored) in listOf(clear to "NO DATA", "NO DATA" to "43 00", "NO DATA" to "43 00 00 00 00 00 00")) {
            assertEquals(stored, emptyList<String>(), read("0101" to status, "03" to stored))
        }
    }

    @Test fun `a bike that answers with something unusable is not reported as absent`() {
        for (reply in listOf("7F 03 11", "43 01")) {
            assertEquals(reply, ElmSession.explain("UNREADABLE REPLY"), failure("0101" to "NO DATA", "03" to reply))
        }
    }

    @Test fun `the light and the number of stored codes, the highest if several computers answer`() = runBlocking {
        assertEquals(0x81, ElmSession(FakeElm(mapOf("0101" to "41 01 00 07 E5 00\n41 01 81 07 E5 00"))).faultStatus())
        assertNull(ElmSession(FakeElm(mapOf("0101" to "NO DATA"))).faultStatus())
    }
}

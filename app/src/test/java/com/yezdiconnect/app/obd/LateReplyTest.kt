package com.yezdiconnect.app.obd

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Test

/** An adapter that works through commands one at a time, so a slow answer still arrives, late. */
private class LinkElm(private val scope: CoroutineScope, private val answer: (String) -> Pair<Long, String>) : ElmTransport {
    private val buffer = StringBuilder()
    private val prompt = Channel<Unit>(Channel.CONFLATED)
    private val toAdapter = Channel<String>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (command in toAdapter) {
                val (ms, text) = answer(command)
                delay(ms)
                scope.launch { delay(30); buffer.append("$text\r\r>"); prompt.trySend(Unit) }
            }
        }
    }

    override suspend fun request(command: String, timeoutMs: Long): String {
        buffer.setLength(0) // like both real transports, a request starts with empty input
        prompt.tryReceive()
        scope.launch { delay(20); toAdapter.send(command) }
        return withTimeoutOrNull(timeoutMs) {
            while ('>' !in buffer) prompt.receive()
            buffer.substring(0, buffer.indexOf(">"))
        } ?: throw ObdTimeoutException("The adapter didn't answer \"$command\" in time.")
    }

    override fun close() {}
}

class LateReplyTest {

    private val bike = mapOf(
        "0100" to "41 00 18 3A 80 00", "0101" to "41 01 81 07 E5 00", "03" to "43 01 01 33", "07" to "47 00",
        "010C" to "41 0C 1A F8", "0111" to "41 11 33", "ATRV" to "12.6V", "ATI" to "ELM327 v1.5",
    )

    /** Answers promptly, except the first [slow] command, which takes [ms]. */
    private fun TestScope.lateOnce(slow: String, ms: Long): ElmSession {
        var first = true
        return ElmSession(
            LinkElm(backgroundScope) { c ->
                val delayMs = if (c == slow && first) ms.also { first = false } else 30L
                delayMs to (bike[c] ?: "OK")
            },
        )
    }

    @Test fun `fault codes are right after a late live value`() = runTest {
        val s = lateOnce("010C", 2_300)
        runCatching { s.read(ObdPid.RPM) }
        assertEquals(listOf("P0133"), s.readFaultCodes().map { it.code })
    }

    @Test fun `the voltage is not read out of the adapter's name after a late value`() = runTest {
        val s = lateOnce("0111", 2_300)
        runCatching { s.read(ObdPid.THROTTLE) }
        assertEquals(12.6, s.batteryVoltage()!!, 0.001)
    }

    @Test fun `a K-line bike connects after auto-detect answers too late`() = runTest {
        var protocol = ""
        val s = ElmSession(
            LinkElm(backgroundScope) { c ->
                if (c.startsWith("ATSP")) protocol = c.removePrefix("ATSP")
                when {
                    c == "0100" && protocol == "0" -> 26_000L to "UNABLE TO CONNECT"
                    c == "0100" && protocol != "5" -> 30L to "UNABLE TO CONNECT"
                    c == "ATDPN" -> 30L to "5"
                    else -> 30L to (bike[c] ?: "OK")
                }
            },
        )
        assertEquals("ISO 14230 KWP2000 (K-line, fast init)", s.initialize().protocol)
    }
}

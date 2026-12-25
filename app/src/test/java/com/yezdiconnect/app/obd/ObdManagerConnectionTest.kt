package com.yezdiconnect.app.obd

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.diag.DiagLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ObdManagerConnectionTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = ObdManager(context, scope, DiagLog())

    @After fun stop() = scope.cancel()

    /** A fake adapter that says when it has been closed; [before] can stall or fail a command. */
    private class Adapter(
        replies: Map<String, String> = FakeElm.canBike,
        private val before: suspend (String) -> Unit = {},
        val fake: FakeElm = FakeElm(replies),
    ) : ElmTransport {
        val closed = CompletableDeferred<Unit>()
        override suspend fun request(command: String, timeoutMs: Long): String {
            before(command)
            return fake.request(command, timeoutMs)
        }
        override fun close() { closed.complete(Unit) }
    }

    private val silentAboutFaults = FakeElm.canBike + mapOf("0101" to "NO DATA", "03" to "NO DATA")

    private fun ObdManager.connectTo(adapter: ElmTransport) = start("OBDII", "00:11:22:33:44:55", true) { adapter }

    private suspend fun <T> Flow<T>.await(match: (T) -> Boolean): T = withTimeout(10_000) { first { match(it) } }

    private suspend fun readOnce(): FaultCodes {
        manager.connectTo(Adapter())
        val read = manager.faultCodes.await { it is FaultCodes.Read }
        manager.disconnect()
        return read
    }

    @Test fun `codes are read after connecting and remembered`() = runBlocking {
        val read = readOnce() as FaultCodes.Read
        assertEquals(listOf("P0133", "P0301"), read.codes.map { it.code })
        assertEquals(read, manager.faultCodes.value)
        assertEquals(read, ObdManager(context, scope, DiagLog()).faultCodes.value)
    }

    @Test fun `a failed read does not replace the last result`() = runBlocking {
        val saved = readOnce()
        manager.connectTo(Adapter(silentAboutFaults))
        manager.faultCodes.await { it is FaultCodes.Failed }
        manager.disconnect()
        assertEquals(saved, manager.faultCodes.value)
    }

    @Test fun `a lost link brings the last result back`() = runBlocking {
        val saved = readOnce()
        var rpmRequests = 0
        manager.connectTo(
            Adapter(silentAboutFaults, before = { if (it == "010C" && ++rpmRequests == 3) throw ObdException("The adapter disconnected.") }),
        )
        manager.state.await { it is ObdState.Failed }
        manager.live.await { it == null }
        manager.faultCodes.await { it == saved }
        Unit
    }

    @Test fun `a pending code is still pending after loading`() = runBlocking {
        manager.connectTo(Adapter(FakeElm.canBike + ("07" to "47 01 02 01")))
        manager.faultCodes.await { it is FaultCodes.Read }
        manager.disconnect()
        val loaded = ObdManager(context, scope, DiagLog()).faultCodes.value as FaultCodes.Read
        assertEquals(listOf(Dtc("P0133"), Dtc("P0301"), Dtc("P0201", pending = true)), loaded.codes)
    }

    @Test fun `a read that finishes after its connection is gone publishes nothing`() = runBlocking {
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        manager.connectTo(Adapter(before = { if (it == "03") { asked.complete(Unit); answer.await() } }))
        withTimeout(10_000) { asked.await() }
        manager.disconnect()
        answer.complete(Unit)
        withTimeout(10_000) { scope.coroutineContext.job.children.forEach { it.join() } }
        assertEquals(FaultCodes.NotRead, manager.faultCodes.value)
        assertEquals(FaultCodes.NotRead, ObdManager(context, scope, DiagLog()).faultCodes.value)
    }

    @Test fun `engine speed is read far more often than the throttle`() = runBlocking {
        val enough = CompletableDeferred<Unit>()
        var rpmRequests = 0
        val adapter = Adapter(before = { if (it == "010C" && ++rpmRequests == 12) enough.complete(Unit) })
        manager.connectTo(adapter)
        withTimeout(10_000) { enough.await() }
        manager.disconnect()
        withTimeout(10_000) { adapter.closed.await() }
        val rpm = adapter.fake.sent.count { it == "010C" }
        val throttle = adapter.fake.sent.count { it == "0111" }
        assertTrue("$rpm x 010C, $throttle x 0111", rpm >= 10 && throttle > 0 && rpm >= 3 * throttle)
        assertNull(manager.live.value)
    }
}

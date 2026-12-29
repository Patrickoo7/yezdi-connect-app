package com.yezdiconnect.app.obd

import com.yezdiconnect.app.diag.DiagLog
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A link to an ELM327-compatible adapter (Bluetooth LE, classic Bluetooth, or a test fake). */
interface ElmTransport {
    /**
     * Sends [command] (without "\r") and returns everything the adapter replies before its '>' prompt.
     * Throws [ObdTimeoutException] when no prompt arrives in time, [ObdException] when the link is lost.
     */
    suspend fun request(command: String, timeoutMs: Long): String
    fun close()
}

open class ObdException(message: String) : Exception(message)

/** The adapter didn't answer in time. Often temporary (e.g. a slow K-line reply), unlike a lost link. */
class ObdTimeoutException(message: String) : ObdException(message)

/** The bike says it has a stored fault, but not which one: an earlier "no codes" is no longer true. */
class UnreadableFaultException(message: String) : ObdException(message)

/** What the adapter and the bike's engine computer (ECU) told us when connecting. */
data class ObdInfo(val adapter: String, val protocol: String, val supportedPids: Set<Int>)

/**
 * Talks OBD-II through an ELM327-compatible adapter. Read-only: it never sends commands that
 * clear codes or change anything on the bike.
 *
 * Every exchange is reported to [log] (for "Share diagnostics"). Set [verbose] to false while
 * polling to keep the log short: then only timeouts and newly appearing errors are logged.
 *
 * [onSilence] is called as soon as a reply is missing, before getting back in step, which can take 9 s.
 */
class ElmSession(
    private val io: ElmTransport,
    private val log: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val onSilence: () -> Unit = {},
) {
    @Volatile var verbose: Boolean = true

    /** Last error logged per command while not verbose, so a repeating "NO DATA" is logged once. */
    private val quietErrors = mutableMapOf<String, String>()

    /** Held across a request and its resync, so no other command can receive the late reply. */
    private val lock = Mutex()

    private suspend fun cmd(command: String, timeoutMs: Long = 2_000): List<String> {
        var start = 0L
        val raw = lock.withLock {
            start = clock()
            try {
                io.request(command, timeoutMs)
            } catch (e: ObdException) {
                log("$command ✕ ${e.message} (${clock() - start} ms)")
                if (e is ObdTimeoutException) {
                    onSilence()
                    resync()
                }
                throw e
            }
        }
        val lines = ElmResponse.lines(raw)
        val error = ElmResponse.error(lines)
        val shouldLog = verbose || synchronized(quietErrors) {
            if (error == null) {
                quietErrors.remove(command)
                false
            } else {
                quietErrors.put(command, error) != error
            }
        }
        if (shouldLog) log("$command → ${DiagLog.visible(raw.trim())} (${clock() - start} ms)")
        return lines
    }

    /**
     * Resets the adapter, finds the bike's protocol and asks which values the ECU supports.
     * If the adapter's auto-detect fails, the protocols bikes use are tried one by one
     * (some motorcycle ECUs only answer when the K-line protocol is set explicitly).
     * [onProgress] gets short, rider-friendly status texts.
     */
    suspend fun initialize(onProgress: (String) -> Unit = {}): ObdInfo {
        onProgress("Resetting the adapter…")
        val id = cmd("ATZ", 3_000).lastOrNull { it.startsWith("ELM") || it.startsWith("STN") || it.startsWith("OBDLINK") }
            ?: "ELM327-compatible"
        for (c in listOf("ATE0", "ATL0", "ATS1", "ATH0", "ATAT1")) cmd(c)

        var first: List<String>? = null
        var firstError: String? = null
        for ((protocol, label, timeout) in PROTOCOL_ATTEMPTS) {
            onProgress(label)
            cmd("ATSP$protocol")
            val reply = try {
                cmd("0100", timeout)
            } catch (e: ObdTimeoutException) {
                null
            }
            val error = when {
                reply == null -> "NO ANSWER"
                ElmResponse.error(reply) != null -> ElmResponse.error(reply)
                ElmResponse.payload(reply, 0x01, 0x00) == null -> "UNREADABLE REPLY"
                else -> null
            }
            if (error == null) {
                first = reply
                break
            }
            log("Protocol ${if (protocol == "0") "auto-detect" else protocolName(protocol)} failed: $error")
            if (firstError == null) firstError = error
        }
        if (first == null) {
            throw ObdException(explain(firstError ?: "NO DATA") + " The app tried auto-detect and each K-line and CAN protocol.")
        }

        onProgress("Asking which values the bike shares…")
        val supported = mutableSetOf<Int>()
        var base = 0x00
        var reply: List<String>? = first
        while (reply != null) {
            val data = ElmResponse.payload(reply, 0x01, base) ?: break
            val pids = ObdDecoders.supportedPids(base, data)
            supported += pids
            base += 0x20
            reply = if (base in pids && base <= 0xA0) cmd("01%02X".format(base)) else null
        }
        if (supported.isEmpty()) throw ObdException("The bike answered, but in a format the app doesn't understand yet.")

        val protocol = cmd("ATDPN").firstOrNull()?.removePrefix("A") ?: "?"
        return ObdInfo(adapter = id, protocol = protocolName(protocol), supportedPids = supported - listOf(0x20, 0x40, 0x60, 0x80, 0xA0, 0xC0))
    }

    /** One mode 01 value, or null if the ECU didn't answer it. Throws [ObdTimeoutException] on timeout. */
    suspend fun read(pid: ObdPid): Double? {
        val lines = cmd("01%02X".format(pid.pid))
        if (ElmResponse.error(lines) != null) return null
        return ElmResponse.payload(lines, 0x01, pid.pid)?.let(pid.decode)
    }

    /** The check-engine light and the number of stored codes (mode 01 PID 01, first byte); null when the bike didn't say. */
    suspend fun faultStatus(): Int? = faultStatus(cmd("0101"))

    // "41 01 A …": A = 0 means no stored codes and check-engine light off. Several computers may answer.
    private fun faultStatus(lines: List<String>): Int? = ElmResponse.frames(lines)
        .filter { it.size > 2 && it[0] == 0x41 && it[1] == 0x01 }
        .maxOfOrNull { it[2] }

    /**
     * Stored (mode 03) and pending (mode 07) fault codes. An empty list means the bike said it has none;
     * when it didn't answer, or reports a fault (mode 01 PID 01) that can't be read, this throws.
     */
    suspend fun readFaultCodes(): List<Dtc> {
        // A timeout counts as no answer; a lost link still throws.
        suspend fun ask(command: String) = try {
            cmd(command, 5_000)
        } catch (e: ObdTimeoutException) {
            emptyList()
        }
        val status = faultStatus(ask("0101"))
        return try {
            codes(status, ::ask)
        } catch (e: ObdException) {
            // Whatever went wrong: the bike has reported a fault, so an earlier "no codes" is no longer true.
            if (status == null || status == 0) throw e
            throw UnreadableFaultException(e.message.orEmpty())
        }
    }

    private suspend fun codes(status: Int?, ask: suspend (String) -> List<String>): List<Dtc> {
        val reply = ask("03")
        val stored = DtcDecoder.decode(reply, 0x03)
        val pending = DtcDecoder.decode(ask("07"), 0x07)
        if (stored.isEmpty() && status != 0) {
            if (status != null) throw UnreadableFaultException("The bike reports a stored fault, but the app couldn't read which one. Try again.")
            if (!saysNoCodes(reply)) {
                // Something came back from the bike, just nothing usable.
                val error = ElmResponse.error(reply) ?: if (ElmResponse.frames(reply).isEmpty()) "NO DATA" else "UNREADABLE REPLY"
                throw ObdException(explain(error))
            }
        }
        return stored + pending.filter { p -> stored.none { it.code == p.code } }
    }

    /** A whole, undamaged mode 03 reply holding only zeros. A cut-short one must not pass for "no codes". */
    private fun saysNoCodes(reply: List<String>): Boolean {
        if (ElmResponse.error(reply) != null || reply.any { '<' in it }) return false
        val answers = ElmResponse.frames(reply).filter { it.firstOrNull() == 0x43 }
        return answers.isNotEmpty() && answers.all { frame -> frame.size > 1 && frame.drop(1).all { it == 0 } }
    }

    suspend fun readVin(): String? = cmd("0902", 5_000).let(ObdDecoders::vin)

    /** Battery voltage measured by the adapter at the OBD port. */
    suspend fun batteryVoltage(): Double? = ObdDecoders.adapterVoltage(cmd("ATRV"))

    /**
     * After a timeout the adapter may still send its late reply, which would then be taken as the
     * answer to the next command (and every answer after it would be off by one). Ask for the
     * adapter's ID until it comes back, so request and reply line up again.
     */
    private suspend fun resync() {
        var heard = false
        repeat(3) {
            val reply = try {
                io.request("ATI", 3_000)
            } catch (e: ObdTimeoutException) {
                return@repeat
            }
            heard = true
            if (reply.contains("ELM", ignoreCase = true) || reply.contains("STN", ignoreCase = true)) {
                log("Resynced with the adapter")
                return
            }
            // That was a late answer, so ours is still coming: let it arrive, and the next request drops it.
            delay(300)
        }
        // Total silence is a lost link, not a slow reply: end now instead of leaving old numbers on screen.
        if (!heard) throw ObdException(ADAPTER_SILENT)
        log("Resync with the adapter didn't confirm")
    }

    fun close() = io.close()

    private data class Attempt(val protocol: String, val label: String, val timeoutMs: Long)

    companion object {
        const val ADAPTER_SILENT = "The adapter stopped answering. Is it still plugged in and powered?"
        const val BIKE_SILENT = "The bike stopped answering. Turn the ignition on, then tap Try again."

        private val PROTOCOL_ATTEMPTS = listOf(
            Attempt("0", "Looking for the bike's protocol (can take 25 s)…", 25_000),
            Attempt("5", "Trying K-line (fast init)…", 10_000),
            Attempt("4", "Trying K-line (slow init)…", 10_000),
            Attempt("3", "Trying K-line (ISO 9141)…", 10_000),
            Attempt("6", "Trying CAN (500 kbit/s)…", 10_000),
            Attempt("8", "Trying CAN (250 kbit/s)…", 10_000),
        )

        fun explain(error: String): String = when (error) {
            "UNABLE TO CONNECT", "NO DATA", "NO ANSWER" ->
                "The adapter found no engine computer. Is the ignition on, the kill switch on RUN, and the cable firmly plugged in?"
            "BUS INIT", "BUS ERROR", "CAN ERROR" -> "The adapter couldn't talk to the bike (bus error). Check the cable/adapter fit."
            "STOPPED" -> "The adapter stopped the request. Try again."
            "UNREADABLE REPLY" -> "The bike answered, but in a format the app doesn't understand yet."
            else -> "The adapter replied \"$error\"."
        }

        fun protocolName(number: String): String = when (number.trim()) {
            "1" -> "SAE J1850 PWM"
            "2" -> "SAE J1850 VPW"
            "3" -> "ISO 9141-2 (K-line)"
            "4" -> "ISO 14230 KWP2000 (K-line, slow init)"
            "5" -> "ISO 14230 KWP2000 (K-line, fast init)"
            "6" -> "CAN 11-bit 500 kbit/s"
            "7" -> "CAN 29-bit 500 kbit/s"
            "8" -> "CAN 11-bit 250 kbit/s"
            "9" -> "CAN 29-bit 250 kbit/s"
            else -> "Protocol $number"
        }
    }
}

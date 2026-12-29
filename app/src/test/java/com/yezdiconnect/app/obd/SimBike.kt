package com.yezdiconnect.app.obd

import kotlinx.coroutines.delay
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/** A bike behind a real ObdManager: only the adapter is simulated, with a realistic answer time. */
class SimBike(private val pidMs: Long = 80, private val noDataMs: Long = 200) : ElmTransport {
    @Volatile var ignition = true
    @Volatile var rpm = 0.0
    @Volatile var speed = 0
    @Volatile var celsius = 30
    @Volatile var volts = 12.6
    @Volatile var codes = "43 00"
    @Volatile var status = "41 01 00 07 E5 00"
    @Volatile var silent = false
    val sent = CopyOnWriteArrayList<String>()

    fun ride() { rpm = 4_200.0; speed = 62; celsius = 88; volts = 14.1 }

    /** The engine is off, the ignition still on. */
    fun stop() { rpm = 0.0; speed = 0; volts = 12.7 }

    /** The check-engine light comes on, with a stored P0301. */
    fun lightOn() { status = "41 01 81 07 E5 00"; codes = "43 01 03 01" }

    /** The starter pulls the voltage down, and the battery is only charged a second after the engine runs. */
    suspend fun startEngine() {
        volts = 10.6; rpm = 250.0
        delay(700)
        volts = 12.5; rpm = 1_500.0
        delay(1_000)
        volts = 14.1
    }

    override suspend fun request(command: String, timeoutMs: Long): String {
        sent += command
        if (silent) { delay(timeoutMs); throw ObdTimeoutException("silent") }
        val reply = when {
            command == "ATRV" -> { delay(40); String.format(Locale.ROOT, "%.1fV", volts) }
            command == "ATI" -> { delay(5); "ELM327 v1.5" }
            command.startsWith("AT") -> { delay(5); FakeElm.canBike[command] ?: "OK" }
            !ignition -> { delay(noDataMs); "NO DATA" }
            else -> {
                delay(pidMs)
                when (command) {
                    // Lists PID 01 (the check-engine light) on top of what FakeElm's bike lists.
                    "0100" -> "41 00 98 3A 80 00"
                    "0101" -> status
                    "03" -> codes
                    "07" -> "47 00"
                    "010C" -> (rpm * 4).toInt().let { "41 0C %02X %02X".format(it / 256, it % 256) }
                    "010D" -> "41 0D %02X".format(speed)
                    "0105" -> "41 05 %02X".format(celsius + 40)
                    else -> FakeElm.canBike[command] ?: "NO DATA"
                }
            }
        }
        return reply.replace("\n", "\r") + "\r\r>"
    }

    override fun close() {}
}

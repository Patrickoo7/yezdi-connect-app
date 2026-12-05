package com.yezdiconnect.app.obd

/**
 * Fake adapter whose replies are computed per command, and which remembers the protocol selected
 * with ATSPn, so tests can model bikes that only answer on one protocol. The [reply] function may
 * throw [ObdTimeoutException] to simulate a timeout.
 */
class ScriptedElm(private val reply: ScriptedElm.(String) -> String) : ElmTransport {
    val sent = mutableListOf<String>()
    var protocol = "0"
        private set

    override suspend fun request(command: String, timeoutMs: Long): String {
        sent += command
        if (command.startsWith("ATSP")) protocol = command.removePrefix("ATSP")
        return reply(command).replace("\n", "\r") + "\r\r"
    }

    override fun close() {}
}

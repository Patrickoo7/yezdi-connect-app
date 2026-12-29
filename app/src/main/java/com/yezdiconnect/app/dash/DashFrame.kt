package com.yezdiconnect.app.dash

import com.yezdiconnect.app.protocol.BikeUuids
import java.util.UUID

/** What the dash shows while navigating: the [arrow] by its number, the metres [toTurn] and the metres [remaining]. */
data class DashFrame(val arrow: Int, val toTurn: Int, val remaining: Int) {

    /** The three messages with their addresses, in the order of the official app. */
    fun messages(): List<Pair<UUID, ByteArray>> = listOf(
        BikeUuids.ARROW to byteArrayOf(arrow.toByte()),
        BikeUuids.TO_TURN to lowByteFirst(toTurn),
        BikeUuids.REMAINING to lowByteFirst(remaining / 1000) + (remaining % 1000 / 100).toByte(),
    )

    /** shortcut: 65.5 km is the most that fits, so a turn further away shows as that until it is nearer. */
    private fun lowByteFirst(number: Int) = number.coerceIn(0, 0xFFFF).let { byteArrayOf(it.toByte(), (it shr 8).toByte()) }
}

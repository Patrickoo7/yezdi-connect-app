package com.yezdiconnect.app.bike

import com.yezdiconnect.app.ble.GattText
import com.yezdiconnect.app.protocol.BikeUuids
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Writes a bike Bluetooth recording as readable text lines, e.g.
 * ```
 * 08:21:03.412 +   12.345 NOTIFY 8410  01 0A 3F 00  |..?.|
 * 08:21:03.900 +   12.833 NOTIFY 8410  (same value 9× more)
 * 08:21:04.120 +   13.053 ===== Engine started =====
 * ```
 * A value that repeats unchanged is written once, then summarised when it changes (or at a
 * marker), so a long recording stays small. Not thread-safe: callers synchronise.
 */
class RecordingWriter(private val start: Long, private val sink: (String) -> Unit) {

    private class Last(val value: ByteArray, var repeats: Int = 0, var lastAt: Long = 0)

    private val last = LinkedHashMap<UUID, Last>()
    private val lastRead = HashMap<UUID, ByteArray>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    var notifications = 0
        private set

    fun header(lines: List<String>) {
        sink("# Yezdi Connect bike recording")
        lines.forEach { sink("# $it") }
        sink("# Times: wall clock, then seconds since the start. Values: hex, then |text|.")
    }

    fun service(uuid: UUID) = sink("SERVICE $uuid")

    fun characteristic(uuid: UUID, properties: Int, descriptors: List<UUID>) {
        val desc = if (descriptors.isEmpty()) "" else "  descriptors: " + descriptors.joinToString(" ") { shortId(it) }
        sink("  CHAR ${shortId(uuid).padEnd(5)} $uuid  [${GattText.properties(properties)}]$desc")
    }

    fun name(uuid: UUID, text: String, time: Long) =
        sink("${stamp(time)} NAME   ${shortId(uuid).padEnd(5)} $text")

    fun read(uuid: UUID, value: ByteArray, time: Long) {
        if (lastRead[uuid]?.contentEquals(value) == true) return
        lastRead[uuid] = value.copyOf()
        sink("${stamp(time)} READ   ${shortId(uuid).padEnd(5)} ${hexAscii(value)}")
    }

    fun failed(what: String, uuid: UUID, status: String, time: Long) =
        sink("${stamp(time)} FAILED $what ${shortId(uuid)}: $status")

    fun notification(uuid: UUID, value: ByteArray, time: Long) {
        notifications++
        val prev = last[uuid]
        if (prev != null && prev.value.contentEquals(value)) {
            prev.repeats++
            prev.lastAt = time
            return
        }
        flush(uuid)
        last[uuid] = Last(value.copyOf())
        sink("${stamp(time)} NOTIFY ${shortId(uuid).padEnd(5)} ${hexAscii(value)}")
    }

    /** A rider-pressed marker such as "Engine started". Pending repeats are written first. */
    fun marker(label: String, time: Long) {
        flushAll()
        sink("${stamp(time)} ===== $label =====")
    }

    fun note(text: String, time: Long) {
        flushAll()
        sink("${stamp(time)} NOTE   $text")
    }

    fun finish(reason: String, time: Long) {
        flushAll()
        sink("${stamp(time)} END    $reason ($notifications notifications)")
    }

    private fun flushAll() = last.keys.toList().forEach(::flush)

    private fun flush(uuid: UUID) {
        val prev = last[uuid] ?: return
        if (prev.repeats > 0) {
            sink("${stamp(prev.lastAt)} NOTIFY ${shortId(uuid).padEnd(5)} (same value ${prev.repeats}× more)")
            prev.repeats = 0
        }
    }

    private fun stamp(time: Long): String =
        "${timeFormat.format(Date(time))} +${"%9.3f".format(Locale.US, (time - start) / 1000.0)}"

    companion object {
        private const val BASE_SUFFIX = "-0000-1000-8000-00805f9b34fb"

        /** "8410" for the bike's vendor UUIDs, "2902" for standard 16-bit ones, the full UUID otherwise. */
        fun shortId(uuid: UUID): String {
            val s = uuid.toString().lowercase()
            return when {
                BikeUuids.isBikeUuid(uuid) -> s.takeLast(4).uppercase()
                s.startsWith("0000") && s.endsWith(BASE_SUFFIX) -> s.substring(4, 8).uppercase()
                else -> s
            }
        }

        fun hexAscii(value: ByteArray): String =
            if (value.isEmpty()) "(empty)" else "${GattText.hex(value)}  |${GattText.ascii(value)}|"
    }
}

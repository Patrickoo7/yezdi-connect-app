package com.yezdiconnect.app.diag

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * In-memory log of what the app did, sent to the developer with "Share diagnostics".
 * Thread-safe; keeps only the newest [capacity] lines. Nothing is written to disk unless the app
 * crashes (see [CrashReporter]) or the rider shares a report.
 */
class DiagLog(private val capacity: Int = 3000, private val clock: () -> Long = System::currentTimeMillis) {

    data class Entry(val time: Long, val tag: String, val message: String)

    private val entries = ArrayDeque<Entry>(capacity)

    fun log(tag: String, message: String) {
        val entry = Entry(clock(), tag, message)
        synchronized(entries) {
            if (entries.size >= capacity) entries.removeFirst()
            entries.addLast(entry)
        }
    }

    fun snapshot(): List<Entry> = synchronized(entries) { entries.toList() }

    /** Formatted lines, oldest first; [last] limits it to the newest N. */
    fun lines(last: Int = Int.MAX_VALUE): List<String> = snapshot().takeLast(last).map(::format)

    companion object {
        private val timeFormat = ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }

        fun format(e: Entry): String = "${timeFormat.get()!!.format(Date(e.time))} ${e.tag.padEnd(5)} ${e.message}"

        /** Makes control characters visible, e.g. the carriage returns in an OBD adapter's reply. */
        fun visible(raw: String): String = raw.replace("\r\n", "↵").replace("\r", "⏎").replace("\n", "↵")
    }
}

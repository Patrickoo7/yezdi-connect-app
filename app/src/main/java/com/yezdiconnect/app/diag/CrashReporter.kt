package com.yezdiconnect.app.diag

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves the details of a crash (stack trace + the last log lines) so the rider can send them with
 * "Share diagnostics" after reopening the app. Android still shows its usual "app stopped" message.
 */
object CrashReporter {
    private const val FILE_NAME = "crash-last.txt"
    private const val LOG_LINES = 300

    fun install(filesDir: File, log: DiagLog) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { write(filesDir, thread.name, error, log.lines(last = LOG_LINES), System.currentTimeMillis()) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun write(dir: File, threadName: String, error: Throwable, recentLog: List<String>, time: Long) {
        val text = buildString {
            appendLine("Crash at ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(time))} on thread \"$threadName\"")
            appendLine(error.stackTraceToString().trimEnd())
            appendLine()
            appendLine("--- last ${recentLog.size} log lines before the crash ---")
            recentLog.forEach(::appendLine)
        }
        File(dir, FILE_NAME).writeText(text)
    }

    /** The saved crash report, or null if the app hasn't crashed since it was last dismissed. */
    fun lastCrash(dir: File): String? = File(dir, FILE_NAME).takeIf { it.isFile }?.readText()

    fun clear(dir: File) {
        File(dir, FILE_NAME).delete()
    }
}

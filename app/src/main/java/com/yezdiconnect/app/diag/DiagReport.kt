package com.yezdiconnect.app.diag

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.core.content.FileProvider
import com.yezdiconnect.app.BuildConfig
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.nav.ManeuverType
import com.yezdiconnect.app.nav.PhoneNotificationListener
import com.yezdiconnect.app.obd.ObdState
import com.yezdiconnect.app.ui.Permissions
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Builds the "Share diagnostics" text file and hands it to the Android share sheet.
 * Contents: app/phone versions, permission states, OBD state, the last OBD connection attempt,
 * the last crash (if any) and the in-memory log. Caller and sender names are never logged.
 */
object DiagReport {

    fun build(app: YezdiApp, now: Long = System.currentTimeMillis()): String = buildString {
        appendLine("Yezdi Connect diagnostics")
        appendLine("Created:        ${stamp(now, "yyyy-MM-dd HH:mm:ss")}")
        appendLine("App:            ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE})")
        appendLine("Phone:          ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Google Maps:    ${googleMapsVersion(app) ?: "not installed"}")
        appendLine("Map key:        ${if (app.mapKey.value.value == null) "none" else "added"}")
        appendLine("Power saving:   ${yesNo(app.getSystemService(PowerManager::class.java).isPowerSaveMode)}")
        appendLine("GPS, last ride: ${app.rideRecorder.gpsPace}")
        appendLine("Dash arrows:    ${ManeuverType.entries.joinToString { "$it ${app.dash.arrows.number(it)}" }}")
        appendLine()
        appendLine("Permissions")
        appendLine("  Location:            ${yesNo(Permissions.hasLocation(app))}")
        appendLine("  Notification access: ${yesNo(Permissions.hasNotificationAccess(app))}")
        appendLine("  Appear on top:       ${yesNo(Permissions.canComeBack(app))}")
        appendLine("  Bluetooth:           ${yesNo(Permissions.hasBluetooth(app))}")
        appendLine("  Battery unrestricted: ${yesNo(Permissions.ignoresBatteryOptimizations(app))}")
        appendLine("  Post notifications:  ${yesNo(Permissions.hasPostNotifications(app))}")
        appendLine()
        appendLine("OBD")
        appendLine("  State:         ${describe(app.obd.state.value)}")
        appendLine("  Saved adapter: ${app.obd.savedAdapter?.let { "${it.name} (${it.address}, ${if (it.ble) "BLE" else "classic"})" } ?: "none"}")
        appendLine()
        appendLine("Bike recorder:  ${app.bikeRecorder.state.value.javaClass.simpleName}")
        val pictures = app.turnPictures.all()
        if (pictures.isNotEmpty()) {
            appendLine()
            appendLine("--- turn pictures (${pictures.size}) ---")
            pictures.forEach { (picture, turn) -> appendLine("$turn $picture") }
        }
        val transcript = app.obd.lastConnectTranscript
        if (transcript.isNotEmpty()) {
            appendLine()
            appendLine("--- last OBD connection attempt (${transcript.size} lines) ---")
            transcript.forEach(::appendLine)
        }
        CrashReporter.lastCrash(app.filesDir)?.let {
            appendLine()
            appendLine("--- last crash ---")
            appendLine(it.trimEnd())
        }
        val lines = app.diag.lines()
        appendLine()
        appendLine("--- log (${lines.size} lines, oldest first) ---")
        lines.forEach(::appendLine)
    }

    /** Writes the report to a file and opens the share sheet. */
    fun share(context: Context, app: YezdiApp) {
        val dir = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // only ever keep the newest report
        val file = File(dir, "yezdi-diagnostics-${stamp(System.currentTimeMillis(), "yyyyMMdd-HHmmss")}.txt")
        file.writeText(build(app))
        app.diag.log("APP", "Shared diagnostics (${file.length()} bytes)")
        shareFiles(context, listOf(file), "Yezdi Connect diagnostics")
    }

    /** Opens the share sheet for the app's own files (diagnostics, bike recordings or rides). */
    fun shareFiles(context: Context, files: List<File>, title: String, type: String = "text/plain") {
        val uris = files.map { FileProvider.getUriForFile(context, "${context.packageName}.files", it) }
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.single())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        send.setType(type)
            .putExtra(Intent.EXTRA_SUBJECT, title)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val chooser = Intent.createChooser(send, title)
        if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    private fun describe(state: ObdState): String = when (state) {
        ObdState.Idle -> "not connected"
        is ObdState.Connecting -> "connecting to ${state.adapterName}: ${state.step}"
        is ObdState.Connected -> "connected to ${state.adapterName}; ${state.info.adapter}; ${state.info.protocol}; " +
            "${state.info.supportedPids.size} values; VIN ${state.vin ?: "unknown"}"
        is ObdState.Failed -> "failed (${state.adapterName}): ${state.message}"
    }

    @Suppress("DEPRECATION") // getPackageInfo(String, Int) is fine for a version lookup
    private fun googleMapsVersion(context: Context): String? = runCatching {
        context.packageManager.getPackageInfo(PhoneNotificationListener.GOOGLE_MAPS, 0).versionName
    }.getOrNull()

    private fun yesNo(b: Boolean) = if (b) "yes" else "NO"

    private fun stamp(time: Long, pattern: String) = SimpleDateFormat(pattern, Locale.US).format(Date(time))
}

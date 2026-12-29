package com.yezdiconnect.app

import android.app.Application
import android.os.Build
import com.yezdiconnect.app.bike.BikeRecorder
import com.yezdiconnect.app.dash.LoggingDashLink
import com.yezdiconnect.app.diag.CrashReporter
import com.yezdiconnect.app.diag.DiagLog
import com.yezdiconnect.app.map.MapKey
import com.yezdiconnect.app.obd.ObdManager
import com.yezdiconnect.app.rides.RideDatabase
import com.yezdiconnect.app.rides.RideRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Holds the app's long-lived objects (manual dependency wiring, no DI framework). */
class YezdiApp : Application() {
    /** Lives as long as the app process; for work that outlives a screen (e.g. the OBD link). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** What the app did, for "Share diagnostics". */
    val diag = DiagLog()

    val database by lazy { RideDatabase.create(this) }
    val rideRecorder by lazy { RideRecorder(database.rides()) }
    /** Replaced by the real Bluetooth dash link once the protocol is known. */
    val dash by lazy { LoggingDashLink(diag) }
    val obd by lazy { ObdManager(this, appScope, diag) }
    val bikeRecorder by lazy { BikeRecorder(this, appScope, diag) }
    val mapKey by lazy { MapKey(this) }

    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(filesDir, diag)
        diag.log(
            "APP",
            "Started ${BuildConfig.VERSION_NAME} on ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
        )
    }
}

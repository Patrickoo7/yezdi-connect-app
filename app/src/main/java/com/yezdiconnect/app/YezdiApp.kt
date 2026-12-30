package com.yezdiconnect.app

import android.app.Application
import android.os.Build
import com.yezdiconnect.app.bike.BikeRecorder
import com.yezdiconnect.app.bike.RecorderState
import com.yezdiconnect.app.dash.BikeDash
import com.yezdiconnect.app.dash.DashArrows
import com.yezdiconnect.app.diag.CrashReporter
import com.yezdiconnect.app.diag.DiagLog
import com.yezdiconnect.app.map.BikeRoutes
import com.yezdiconnect.app.map.MapKey
import com.yezdiconnect.app.map.RoutePlanner
import com.yezdiconnect.app.map.SavedTrips
import com.yezdiconnect.app.map.currentPosition
import com.yezdiconnect.app.nav.TurnPictures
import com.yezdiconnect.app.obd.FillUpEntry
import com.yezdiconnect.app.obd.FuelEconomy
import com.yezdiconnect.app.obd.ObdManager
import com.yezdiconnect.app.rides.OldRide
import com.yezdiconnect.app.rides.ParkedBike
import com.yezdiconnect.app.rides.RideDatabase
import com.yezdiconnect.app.rides.RideRecorder
import com.yezdiconnect.app.update.AppUpdate
import com.yezdiconnect.app.web.Web
import com.yezdiconnect.app.web.httpsWeb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** Holds the app's long-lived objects (manual dependency wiring, no DI framework). */
class YezdiApp : Application() {
    /** Lives as long as the app process; for work that outlives a screen (e.g. the OBD link). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** What the app did, for "Share diagnostics". */
    val diag = DiagLog()

    val database by lazy { RideDatabase.create(this) }
    val rideRecorder by lazy { RideRecorder(database.rides()) }
    val dash by lazy { BikeDash(this, appScope, diag, DashArrows(this)) }
    val obd by lazy { ObdManager(this, appScope, diag) }
    val bikeRecorder by lazy { BikeRecorder(this, appScope, diag) }
    val mapKey by lazy { MapKey(this) }
    val savedTrips by lazy { SavedTrips(this) }
    val parkedBike by lazy { ParkedBike(this) }
    val turnPictures by lazy { TurnPictures(this) }

    /** An old ride that the rider follows on the map. */
    val followedRide = MutableStateFlow<OldRide?>(null)

    /** Replaced in tests. */
    var web: Web = httpsWeb
    val appUpdate by lazy {
        AppUpdate(this, appScope, { url, headers, json -> web.ask(url, headers, json) }, diag, busy = {
            val recorder = bikeRecorder.state.value
            rideRecorder.live.value != null || recorder is RecorderState.Recording || recorder is RecorderState.Connecting
        })
    }
    val routePlanner by lazy {
        RoutePlanner(
            this, appScope, BikeRoutes({ url, headers, json -> web.ask(url, headers, json) }, diag),
            key = { mapKey.value.value },
            position = { rideRecorder.live.value?.path?.lastOrNull() ?: currentPosition(this) },
            kmPerLitre = {
                val fills = database.rides().fillUps().first().map { FillUpEntry(it.odometerKm, it.litres, it.fullTank) }
                FuelEconomy.fromFillUps(fills)?.average
            },
        )
    }

    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(filesDir, diag)
        diag.log(
            "APP",
            "Started ${BuildConfig.VERSION_NAME} on ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
        )
    }
}

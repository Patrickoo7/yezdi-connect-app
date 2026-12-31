package com.yezdiconnect.app.rides

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.os.BatteryManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.yezdiconnect.app.MainActivity
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.dash.DashState
import com.yezdiconnect.app.dash.Watcher
import com.yezdiconnect.app.nav.NavigationState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/** Records GPS while a ride is active, also with the screen off. Started from the map screen. */
class RideTrackingService : LifecycleService() {

    private val app get() = application as YezdiApp
    private val recorder get() = app.rideRecorder
    private val gps by lazy { getSystemService(LocationManager::class.java) }

    private var signalWatch: Job? = null
    private var parkedWatch: Job? = null
    private var dashWatch: Job? = null
    private var lastStartId = 0
    private var comparedAt = 0L
    /** Whether GPS only looks once a minute. Null while it is off. */
    private var rests: Boolean? = null

    private fun rememberParked() {
        recorder.parked?.let(app.parkedBike::at)
    }

    private val listener = LocationListenerCompat { l ->
        signalWatch?.cancel()
        signalWatch = lifecycleScope.launch {
            delay(SIGNAL_LOST_MS)
            recorder.onSignalLost()
        }
        lifecycleScope.launch {
            recorder.onLocation(
                l.time, l.latitude, l.longitude,
                if (l.hasSpeed()) l.speed * 3.6 else null,
                l.accuracy,
                bikeKmh = app.dash.live.value?.takeIf { !it.stale }?.speedKmh,
            )
            if (recorder.rode?.time == l.time) look(rest = false)
            compareWithBike(l)
        }
    }

    /** Notes the bike's own numbers next to those of GPS. shortcut: only until they have proven right on the road. */
    private fun compareWithBike(l: Location) {
        val bike = app.dash.live.value ?: return
        val ride = recorder.live.value ?: return
        if (l.time - comparedAt < 5_000) return
        comparedAt = l.time
        val speed = if (l.hasSpeed()) String.format(Locale.ROOT, "%.0f", l.speed * 3.6) else "-"
        app.diag.log("BIKE", String.format(Locale.ROOT, "GPS %s km/h, %.2f km. Bike %s", speed, ride.distanceMeters / 1000, bike))
    }

    /** The phone's own GPS, about once a second. Off the bike it only looks once a minute: from there on, Android switches the chip off in between. */
    @SuppressLint("MissingPermission") // the UI only starts this after location permission is granted
    private fun look(rest: Boolean) {
        if (rest == rests) return
        rests = rest
        app.diag.log("RIDE", if (rest) "GPS rests" else "GPS every second")
        // With Google's fused location, asked for the same, the speed stood still for 5 s and more on a Galaxy M31.
        // No minimum time or distance while riding: every fix counts, and standing still must report 0.
        gps.requestLocationUpdates(LocationManager.GPS_PROVIDER, if (rest) REST_MS else 0L, 0f, listener, mainLooper)
    }

    /** Shows in the diagnostics what a ride costs the phone. */
    private fun charge() = getSystemService(BatteryManager::class.java).run {
        "battery ${getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)} %, ${getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) / 1000} mAh"
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        lastStartId = startId
        when (intent?.action) {
            ACTION_STOP -> {
                parkedWatch?.cancel()
                dashWatch?.cancel()
                app.diag.log("RIDE", "Ride recording stopped, ${charge()}")
                lifecycleScope.launch {
                    rememberParked()
                    if (!recorder.stop(System.currentTimeMillis())) {
                        Toast.makeText(this@RideTrackingService, R.string.ride_too_short, Toast.LENGTH_LONG).show()
                    }
                    stopSelf(startId) // a ride started while this one was saving keeps the service
                }
            }
            else -> startRecording(intent?.getBooleanExtra(EXTRA_ENDS_BY_ITSELF, false) == true)
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission") // the UI only starts this after location permission is granted
    private fun startRecording(endsByItself: Boolean) {
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
        )
        app.diag.log("RIDE", "Ride recording started, ${charge()}")
        app.dash.watch(Watcher.Ride, true)
        lifecycleScope.launch { recorder.start(System.currentTimeMillis()) }
        rests = null
        look(rest = false)
        dashWatch?.cancel()
        dashWatch = lifecycleScope.launch {
            var wasConnected = app.dash.state.value == DashState.Connected
            app.dash.state.collect { state ->
                if (wasConnected && state != DashState.Connected && recorder.live.value != null) rememberParked()
                if (state == DashState.Connected) look(rest = false)
                wasConnected = state == DashState.Connected
            }
        }
        parkedWatch?.cancel()
        parkedWatch = lifecycleScope.launch { watchParked(endsByItself) }
    }

    /** Off the bike for 5 minutes, GPS rests. After 30, a ride that Start began ends, unless Google Maps still navigates. */
    private suspend fun watchParked(endsByItself: Boolean) {
        while (true) {
            delay(CHECK_PARKED_MS)
            val live = recorder.live.value ?: continue
            val off = System.currentTimeMillis() - (recorder.rode?.time ?: live.startedAt)
            if (off >= REST_AFTER_MS) look(rest = true)
            if (endsByItself && !NavigationState.active.value && off >= PARKED_MS) {
                val stopId = lastStartId
                dashWatch?.cancel()
                app.diag.log("RIDE", "Ride ended by itself: not on the bike for 30 minutes, ${charge()}")
                // Run outside parkedWatch so a new start while this one is saving doesn't cancel the save.
                lifecycleScope.launch {
                    rememberParked()
                    recorder.stopParked()
                    stopSelf(stopId) // a ride started while this one was saving keeps the service
                }
                return
            }
        }
    }

    override fun onDestroy() {
        gps.removeUpdates(listener)
        app.dash.watch(Watcher.Ride, false)
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.channel_ride), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RideTrackingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ride)
            .setContentTitle(getString(R.string.ride_recording))
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.stop_ride), stop)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "ride"
        private const val NOTIFICATION_ID = 1
        private const val SIGNAL_LOST_MS = 5_000L
        private const val CHECK_PARKED_MS = 60_000L
        private const val PARKED_MS = 30 * 60_000L
        private const val REST_AFTER_MS = 5 * 60_000L
        /** The shortest pause in which Android lets the chip rest without reception too, as in a garage. */
        private const val REST_MS = 60_000L
        private const val ACTION_STOP = "com.yezdiconnect.app.STOP_RIDE"
        internal const val EXTRA_ENDS_BY_ITSELF = "com.yezdiconnect.app.ENDS_BY_ITSELF"

        fun start(context: Context, endsByItself: Boolean = false) = ContextCompat.startForegroundService(
            context,
            Intent(context, RideTrackingService::class.java).putExtra(EXTRA_ENDS_BY_ITSELF, endsByItself),
        )

        fun stop(context: Context) =
            context.startService(Intent(context, RideTrackingService::class.java).setAction(ACTION_STOP))
    }
}

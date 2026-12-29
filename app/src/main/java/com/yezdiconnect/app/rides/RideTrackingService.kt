package com.yezdiconnect.app.rides

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.LocationManager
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Records GPS while a ride is active, also with the screen off. Started from the map screen. */
class RideTrackingService : LifecycleService() {

    private val recorder get() = (application as YezdiApp).rideRecorder
    private val gps by lazy { getSystemService(LocationManager::class.java) }

    private var signalWatch: Job? = null

    private val listener = LocationListenerCompat { l ->
        signalWatch?.cancel()
        signalWatch = lifecycleScope.launch {
            delay(SIGNAL_LOST_MS)
            recorder.onSignalLost()
        }
        lifecycleScope.launch {
            recorder.onLocation(l.time, l.latitude, l.longitude, if (l.hasSpeed()) l.speed * 3.6 else null, l.accuracy)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                (application as YezdiApp).diag.log("RIDE", "Ride recording stopped")
                lifecycleScope.launch {
                    if (!recorder.stop(System.currentTimeMillis())) {
                        Toast.makeText(this@RideTrackingService, R.string.ride_too_short, Toast.LENGTH_LONG).show()
                    }
                    stopSelf(startId) // a ride started while this one was saving keeps the service
                }
            }
            else -> startRecording()
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission") // the UI only starts this after location permission is granted
    private fun startRecording() {
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
        )
        (application as YezdiApp).diag.log("RIDE", "Ride recording started")
        lifecycleScope.launch { recorder.start(System.currentTimeMillis()) }
        // The phone's own GPS, about once a second. With Google's fused location, asked for the same, the speed stood still
        // for 5 s and more on a Galaxy M31. No minimum time or distance: every fix counts, and standing still must report 0.
        gps.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0L, 0f, listener, mainLooper)
    }

    override fun onDestroy() {
        gps.removeUpdates(listener)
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
        private const val ACTION_STOP = "com.yezdiconnect.app.STOP_RIDE"

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, RideTrackingService::class.java))

        fun stop(context: Context) =
            context.startService(Intent(context, RideTrackingService::class.java).setAction(ACTION_STOP))
    }
}

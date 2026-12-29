package com.yezdiconnect.app.map

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.location.LocationManagerCompat
import com.yezdiconnect.app.ui.Permissions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val RECENT_NANOS = 120_000_000_000L

/** Where the phone is: the best position of the last two minutes, or else a new one. Null when there is none or it isn't allowed. */
suspend fun currentPosition(context: Context): Pair<Double, Double>? {
    if (!Permissions.hasLocation(context)) return null
    val manager = context.getSystemService(LocationManager::class.java)
    @SuppressLint("MissingPermission") // checked above
    val known = manager.getProviders(true).mapNotNull(manager::getLastKnownLocation)
        .filter { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < RECENT_NANOS }
        .minByOrNull { it.accuracy }
    val position = known ?: withTimeoutOrNull(15_000) { newPosition(manager) }
    return position?.let { it.latitude to it.longitude }
}

@SuppressLint("MissingPermission") // checked by the caller
private suspend fun newPosition(manager: LocationManager): Location? {
    // The network's position comes at once and is good enough to start a route from. GPS can take a minute.
    val provider = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull(manager::isProviderEnabled) ?: return null
    return suspendCancellableCoroutine { waiting ->
        val signal = CancellationSignal()
        waiting.invokeOnCancellation { signal.cancel() }
        LocationManagerCompat.getCurrentLocation(manager, provider, signal, Runnable::run) { waiting.resume(it) }
    }
}

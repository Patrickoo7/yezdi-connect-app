package com.yezdiconnect.app.dash

import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager

/**
 * The phone's mobile signal, as the bike counts it (1 to 5). Needs no permission,
 * because Android exposes the coarse level without identifying the network.
 */
fun signalBars(context: Context): Int? {
    if (Build.VERSION.SDK_INT < 28) return null
    val level = try {
        context.getSystemService(TelephonyManager::class.java)?.signalStrength?.level
    } catch (_: Exception) {
        return null
    } ?: return null
    return (level + 1).coerceIn(1, 5)
}

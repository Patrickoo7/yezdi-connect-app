package com.yezdiconnect.app.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.yezdiconnect.app.R
import com.yezdiconnect.app.nav.PhoneNotificationListener

object Permissions {
    val location = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    /** Bluetooth permissions needed to find and connect to an OBD adapter. */
    val bluetooth: Array<String> =
        if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION) // BLE scanning needs location before Android 12
        }

    fun hasBluetooth(c: Context) = bluetooth.all {
        ContextCompat.checkSelfPermission(c, it) == PackageManager.PERMISSION_GRANTED
    }

    fun hasLocation(c: Context) =
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun hasPostNotifications(c: Context) =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Whether Android's battery optimization is off for this app (needed to keep rides and the dash link alive). */
    fun ignoresBatteryOptimizations(c: Context): Boolean =
        c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)

    /** Whether this app may come back to the front after it has opened Google Maps. Android calls this "Appear on top". */
    fun canComeBack(c: Context): Boolean = Settings.canDrawOverlays(c)

    fun comeBackSettings(c: Context) = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${c.packageName}"))

    /** Notification access is a special permission granted in system settings, not by a dialog. */
    fun hasNotificationAccess(c: Context): Boolean {
        val enabled = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(c, PhoneNotificationListener::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }
}

/** Opens a system settings [page], or tells the rider to look for it when the phone doesn't have it. */
fun Context.openSettings(page: Intent) {
    try {
        startActivity(page)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.settings_page_missing, Toast.LENGTH_LONG).show()
    }
}

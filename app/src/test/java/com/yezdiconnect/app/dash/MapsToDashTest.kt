package com.yezdiconnect.app.dash

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothProfile
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Icon
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.nav.ManeuverType
import com.yezdiconnect.app.nav.NavigationState
import com.yezdiconnect.app.nav.PhoneNotificationListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** From Google Maps' notification to the bike's dash, with texts in the form of the rider's phone. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31], shadows = [BikeGatt::class])
class MapsToDashTest {
    private val app = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val listener = Robolectric.buildService(PhoneNotificationListener::class.java).create().get()

    @After fun noTurn() = NavigationState.update(null)

    private fun maps(title: String, text: String?, sub: String?): StatusBarNotification {
        val n = Notification.Builder(app, "c").setContentTitle(title).setContentText(text).setSubText(sub).setOngoing(true).setCategory(Notification.CATEGORY_NAVIGATION).build()
        @Suppress("DEPRECATION")
        return StatusBarNotification(PhoneNotificationListener.GOOGLE_MAPS, PhoneNotificationListener.GOOGLE_MAPS, 1, null, 0, 0, 0, n, Process.myUserHandle(), 0)
    }

    private fun maps(title: String, text: String?, sub: String?, icon: Bitmap): StatusBarNotification {
        val exit = PendingIntent.getBroadcast(app, 0, Intent("exit"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(app, "c").setContentTitle(title).setContentText(text).setSubText(sub)
            .setOngoing(true).setCategory(Notification.CATEGORY_NAVIGATION).setLargeIcon(Icon.createWithBitmap(icon))
            .addAction(Notification.Action.Builder(null as Icon?, "Exit navigation", exit).build()).build()
        @Suppress("DEPRECATION")
        return StatusBarNotification(PhoneNotificationListener.GOOGLE_MAPS, PhoneNotificationListener.GOOGLE_MAPS, 1, null, 0, 0, 0, n, Process.myUserHandle(), 0)
    }

    private fun arrowIcon(x: Float, y: Float): Bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).also {
        Canvas(it).drawRect(x, y, x + 8f, y + 8f, Paint().apply { color = Color.WHITE })
    }

    private fun shown(): String {
        ShadowLooper.idleMainLooper()
        return BikeGatt.written.joinToString(", ") { it.replace(": ", "=") }.also { BikeGatt.written.clear() }
    }

    @Test fun `a ride with Google Maps shows on the dash`() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        val bike = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:55").also { shadowOf(it).setName("MY YEZDI") }
        shadowOf(BluetoothAdapter.getDefaultAdapter()).setBondedDevices(setOf(bike))
        BikeGatt.reset()

        listener.onListenerConnected()
        listener.onNotificationPosted(maps("Starting navigation…", null, null))
        assertEquals("no turn yet, so the bike is left alone", 0, shadowOf(bike).bluetoothGatts.size)

        listener.onNotificationPosted(maps("0 m", "Head south", "23 min · 9.4 km · 9:15\u202fpm ETA"))
        val gatt = shadowOf(bike).bluetoothGatts.single()
        BikeGatt.services().forEach(shadowOf(gatt)::addDiscoverableService)
        BikeGatt.onItsOwnThread { shadowOf(gatt).gattCallback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED) }
        assertEquals("8210=01, 8220=00 00, 8230=09 00 04", shown().substringAfter(", "))

        listener.onNotificationPosted(maps("7.4 km", "Stay on NH 48", "21 min · 8.6 km · 9:15\u202fpm ETA"))
        assertEquals("8210=01, 8220=E8 1C, 8230=08 00 06", shown())
        val left = maps("650 m", "Turn left onto MG Road", "5 min · 2.0 km · 9:15\u202fpm ETA")
        listener.onNotificationPosted(left)
        assertEquals("8210=05, 8220=8A 02, 8230=02 00 00", shown())
        listener.onNotificationPosted(left)
        assertEquals("Google Maps repeats itself", "", shown())

        listener.onNotificationPosted(maps("Rerouting…", null, null))
        assertEquals("8210=28, 8220=00 00, 8230=00 00 00", shown())
        listener.onNotificationPosted(left)
        assertEquals("8210=05, 8220=8A 02, 8230=02 00 00", shown())

        val arrows = mapOf(
            "Turn right onto MG Road" to 3, "Sharp right" to 7, "Slight right onto NH 48" to 9, "Slight left onto NH 48" to 13, "Make a U-turn" to 17,
            "Keep left at the fork" to 19, "Sharp left" to 21, "Keep right to stay on Outer Ring Road" to 24, "Merge onto NH 48" to 35,
            "At the roundabout, take the 2nd exit onto MG Road" to 39, "Your destination is on the left" to 36,
            "Emerge Avenue" to 26, // no turn that the app knows, so no arrow
        )
        for ((text, arrow) in arrows) {
            listener.onNotificationPosted(maps("200 m", text, "5 min · 2.0 km · 9:15\u202fpm ETA"))
            assertEquals(text, "8210=%02X, 8220=C8 00, 8230=02 00 00".format(arrow), shown())
        }

        listener.onNotificationRemoved(left)
        assertEquals("8210=1A, 8220=00 00, 8230=00 00 00", shown())
    }

    @Test fun `turn pictures carry the arrow when Google Maps only writes the road name`() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        val bike = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:55").also { shadowOf(it).setName("MY YEZDI") }
        shadowOf(BluetoothAdapter.getDefaultAdapter()).setBondedDevices(setOf(bike))
        BikeGatt.reset()
        listener.onListenerConnected()

        val picL = arrowIcon(2f, 2f)
        val picS = arrowIcon(12f, 12f)

        listener.onNotificationPosted(maps("650 m", "Turn left onto MG Road", "5 min · 2.0 km · 9:15\u202fpm ETA", picL))
        val gatt = shadowOf(bike).bluetoothGatts.single()
        BikeGatt.services().forEach(shadowOf(gatt)::addDiscoverableService)
        BikeGatt.onItsOwnThread { shadowOf(gatt).gattCallback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED) }
        assertEquals("8210=05, 8220=8A 02, 8230=02 00 00", shown().substringAfter(", "))

        // Picture L now speaks for itself next to a plain road name.
        listener.onNotificationPosted(maps("4.9 km", "NH 48", "21 min · 8.6 km · 9:15\u202fpm ETA", picL))
        assertEquals("8210=05, 8220=24 13, 8230=08 00 06", shown())

        // A new picture gives no guessed arrow (26) and its distance, and is noted as unknown.
        listener.onNotificationPosted(maps("4.9 km", "NH 48", "21 min · 8.6 km · 9:15\u202fpm ETA", picS))
        assertEquals("8210=1A, 8220=24 13, 8230=08 00 06", shown())
        val unknown = app.turnPictures.unknown.value.single()
        app.turnPictures.teach(unknown, ManeuverType.SLIGHT_LEFT)
        listener.onNotificationPosted(maps("4.9 km", "NH 48", "21 min · 8.6 km · 9:15\u202fpm ETA", picS))
        assertEquals("8210=0D, 8220=24 13, 8230=08 00 06", shown())

        // An empty title with "towards MG Rd" and picture L gives arrow 5, not rerouting (0x28).
        listener.onNotificationPosted(maps("", "towards MG Rd", "21 min · 8.6 km · 9:15\u202fpm ETA", picL))
        assertEquals("8210=05, 8220=00 00, 8230=08 00 06", shown())
    }
}

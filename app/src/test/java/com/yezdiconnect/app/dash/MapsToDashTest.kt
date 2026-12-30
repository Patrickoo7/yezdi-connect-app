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
import android.os.Looper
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
import java.time.Duration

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

    private fun connectBike() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        val bike = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:55").also { shadowOf(it).setName("MY YEZDI") }
        shadowOf(BluetoothAdapter.getDefaultAdapter()).setBondedDevices(setOf(bike))
        BikeGatt.reset()
        listener.onListenerConnected()
    }

    private fun answerBike() {
        val bike = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:55")
        val gatt = shadowOf(bike).bluetoothGatts.single()
        BikeGatt.services().forEach(shadowOf(gatt)::addDiscoverableService)
        BikeGatt.onItsOwnThread { shadowOf(gatt).gattCallback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED) }
    }

    private fun pass(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    @Test fun `arriving shows the destination flag, while a turn word or picture goes first`() {
        connectBike()
        val picL = arrowIcon(2f, 2f)
        val picPin = arrowIcon(14f, 4f)

        listener.onNotificationPosted(maps("650 m", "Turn left onto MG Road", "5 min · 2.0 km · 9:15\u202fpm ETA", picL))
        answerBike()
        assertEquals("8210=05, 8220=8A 02, 8230=02 00 00", shown().substringAfter(", "))

        // 5.3 km with 5.3 km left is no arrival.
        listener.onNotificationPosted(maps("5.3 km", "Lalbagh", "12 min · 5.3 km · 3:24\u202fpm ETA"))
        assertEquals("8210=1A, 8220=B4 14, 8230=05 00 03", shown())

        // Words that name a turn go first: "Turn left", 20 m of 20 m, stays arrow 5.
        listener.onNotificationPosted(maps("20 m", "Turn left", "0 min · 20 m · 3:12\u202fpm ETA"))
        assertEquals("8210=05, 8220=14 00, 8230=00 00 00", shown())

        // A known picture that names a turn also goes first.
        listener.onNotificationPosted(maps("30 m", "Lalbagh", "0 min · 30 m · 3:12\u202fpm ETA", picL))
        assertEquals("8210=05, 8220=1E 00, 8230=00 00 00", shown())

        // "20 m" with the destination's name and 20 m left gives the flag (8210=24).
        listener.onNotificationPosted(maps("20 m", "Lalbagh", "0 min · 20 m · 3:12\u202fpm ETA"))
        assertEquals("8210=24, 8220=14 00, 8230=00 00 00", shown())

        // And so does the next notification without a distance.
        listener.onNotificationPosted(maps("", "Lalbagh", "0 min · 20 m · 3:12\u202fpm ETA"))
        assertEquals("8210=24, 8220=00 00, 8230=00 00 00", shown())

        // Same with an unknown destination picture.
        listener.onNotificationPosted(maps("20 m", "Lalbagh", "0 min · 20 m · 3:12\u202fpm ETA", picPin))
        assertEquals("8210=24, 8220=14 00, 8230=00 00 00", shown())
        listener.onNotificationPosted(maps("", "Lalbagh", "0 min · 20 m · 3:12\u202fpm ETA", picPin))
        assertEquals("8210=24, 8220=00 00, 8230=00 00 00", shown())
    }

    @Test fun `after arriving the flag stays for half a minute, then the dash is empty`() {
        connectBike()
        val arriving = maps("20 m", "Lalbagh", "0 min · 20 m · 3:12\u202fpm ETA")
        listener.onNotificationPosted(arriving)
        answerBike()
        assertEquals("8210=24, 8220=14 00, 8230=00 00 00", shown().substringAfter(", "))

        // Removing the notification after arriving switches cleanly to 0 m flag with no empty-dash flicker.
        listener.onNotificationRemoved(arriving)
        assertEquals("8210=24, 8220=00 00, 8230=00 00 00", shown())

        pass(29)
        assertEquals("", shown())
        pass(2)
        assertEquals("8210=1A, 8220=00 00, 8230=00 00 00", shown())
    }

    @Test fun `a new navigation takes its place at once`() {
        connectBike()
        val arriving = maps("20 m", "Lalbagh", "0 min · 20 m · 3:12\u202fpm ETA")
        listener.onNotificationPosted(arriving)
        answerBike()
        shown()

        listener.onNotificationRemoved(arriving)
        assertEquals("8210=24, 8220=00 00, 8230=00 00 00", shown())

        pass(10)
        listener.onNotificationPosted(maps("650 m", "Turn left onto MG Road", "5 min · 2.0 km · 9:15\u202fpm ETA"))
        assertEquals("8210=05, 8220=8A 02, 8230=02 00 00", shown())

        pass(30)
        assertEquals("", shown())
    }

    @Test fun `who ends the navigation earlier gets an empty dash at once`() {
        connectBike()
        val early = maps("150 m", "Lalbagh", "1 min · 150 m · 3:12\u202fpm ETA")
        listener.onNotificationPosted(early)
        answerBike()
        assertEquals("8210=24, 8220=96 00, 8230=00 00 01", shown().substringAfter(", "))

        listener.onNotificationRemoved(early)
        assertEquals("8210=1A, 8220=00 00, 8230=00 00 00", shown())

        // Ending at <= 50 m left when the last maneuver was a turn (not DESTINATION) also clears at once.
        val nearTurn = maps("20 m", "Turn left", "0 min · 20 m · 3:12\u202fpm ETA")
        listener.onNotificationPosted(nearTurn)
        assertEquals("8210=05, 8220=14 00, 8230=00 00 00", shown())
        listener.onNotificationRemoved(nearTurn)
        assertEquals("8210=1A, 8220=00 00, 8230=00 00 00", shown())
    }

    @Test fun `rerouting or searching for GPS near the destination shows rerouting, not the flag`() {
        connectBike()
        val picL = arrowIcon(2f, 2f)
        listener.onNotificationPosted(maps("650 m", "Turn left onto MG Road", "5 min · 2.0 km · 9:15\u202fpm ETA", picL))
        answerBike()
        assertEquals("8210=05, 8220=8A 02, 8230=02 00 00", shown().substringAfter(", "))

        listener.onNotificationPosted(maps("Rerouting…", "", "0 min · 30 m · 3:12\u202fpm ETA"))
        assertEquals("8210=28, 8220=00 00, 8230=00 00 00", shown())

        listener.onNotificationPosted(maps("20 m", "Lalbagh", "0 min · 20 m · 3:12\u202fpm ETA"))
        assertEquals("8210=24, 8220=14 00, 8230=00 00 00", shown())

        listener.onNotificationPosted(maps("Searching for GPS…", "", "0 min · 40 m · 3:12\u202fpm ETA", picL))
        assertEquals("8210=28, 8220=00 00, 8230=00 00 00", shown())

        listener.onNotificationPosted(maps("20 m", "Lalbagh", "0 min · 20 m · 3:12\u202fpm ETA"))
        assertEquals("8210=24, 8220=14 00, 8230=00 00 00", shown())

        listener.onNotificationPosted(maps("Starting navigation…", "", "0 min · 30 m · 3:12\u202fpm ETA"))
        assertEquals("8210=28, 8220=00 00, 8230=00 00 00", shown())
    }

    @Test fun `a straight arrow with nothing left behind it is the destination`() {
        connectBike()
        val straight = arrowIcon(2f, 14f)
        listener.onNotificationPosted(maps("0 m", "Head north", "5 min · 2.0 km · 9:15\u202fpm ETA", straight))
        answerBike()
        assertEquals("8210=01, 8220=00 00, 8230=02 00 00", shown().substringAfter(", "))
        listener.onNotificationPosted(maps("300 m", "NH 48", "3 min · 1.2 km · 9:15\u202fpm ETA", straight))
        assertEquals("on the way it stays what it is", "8210=01, 8220=2C 01, 8230=01 00 02", shown())
        listener.onNotificationPosted(maps("40 m", "Continue straight", "0 min · 40 m · 3:12\u202fpm ETA", straight))
        assertEquals("Google's own words go first", "8210=01, 8220=28 00, 8230=00 00 00", shown())

        val last = maps("20 m", "Lalbagh", "0 min · 20 m · 3:12\u202fpm ETA", straight)
        listener.onNotificationPosted(last)
        assertEquals("8210=24, 8220=14 00, 8230=00 00 00", shown())
        listener.onNotificationRemoved(last)
        assertEquals("8210=24, 8220=00 00, 8230=00 00 00", shown())
    }
}

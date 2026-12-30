package com.yezdiconnect.app.nav

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Icon
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.MainActivity
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.map.Plan
import com.yezdiconnect.app.map.Stop
import com.yezdiconnect.app.map.Trip
import com.yezdiconnect.app.web.Web
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PhoneNotificationListenerTest {

    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val service = Robolectric.setupService(PhoneNotificationListener::class.java)

    private fun notification(title: String, text: String, category: String? = null, ongoing: Boolean = false) =
        Notification.Builder(app, "c").setContentTitle(title).setContentText(text)
            .setCategory(category).setOngoing(ongoing).build()

    private fun posted(pkg: String, n: Notification) =
        StatusBarNotification(pkg, pkg, 1, null, 1000, 1, 0, n, Process.myUserHandle(), 0L)

    private val turn get() = notification("350 m", "Turn left onto MG Road", ongoing = true)

    // NavigationState is a process-wide object: neither inherit another test's turn nor leave one behind.
    @Before @After fun noTurn() = NavigationState.update(null)

    @Test fun `reconnecting drops a turn whose navigation has ended`() {
        service.onNotificationPosted(posted(PhoneNotificationListener.GOOGLE_MAPS, turn))
        service.onListenerConnected()
        assertNull(NavigationState.maneuver.value)
    }

    @Test fun `reconnecting picks up the navigation that is running`() {
        shadowOf(service).addActiveNotification(PhoneNotificationListener.GOOGLE_MAPS, 1, turn)
        service.onListenerConnected()
        val m = NavigationState.maneuver.value!!
        assertEquals(ManeuverType.TURN_LEFT, m.type)
        assertEquals(350.0, m.distance!!.meters, 0.001)
    }

    @Test fun `caller and sender names are never logged`() {
        service.onNotificationPosted(
            posted("com.whatsapp", notification("Asha Rao", "hi", Notification.CATEGORY_MESSAGE)),
        )
        service.onNotificationPosted(
            posted("com.google.android.dialer", notification("Asha Rao", "Incoming call", Notification.CATEGORY_CALL)),
        )
        assertFalse(app.diag.lines().any { "Asha" in it })
        assertFalse(ShadowLog.getLogs().any { "Asha" in it.msg })
    }

    private fun logged() = app.diag.lines() + ShadowLog.getLogs().map { it.msg }

    private fun assertMapsTextHidden(n: Notification) {
        service.onNotificationPosted(posted(PhoneNotificationListener.GOOGLE_MAPS, n))
        assertFalse(logged().any { "Asha" in it })
        assertTrue(app.diag.lines().any { "text not logged" in it })
    }

    @Test fun `maps sharing notification keeps the name out of the log`() =
        assertMapsTextHidden(notification("Asha Rao is sharing their location", "Tap to view"))

    @Test fun `ongoing maps sharing notification keeps the name out of the log`() =
        assertMapsTextHidden(notification("Sharing location", "With Asha Rao", ongoing = true))

    @Test fun `navigation text that is not a turn is still logged`() {
        service.onNotificationPosted(
            posted(PhoneNotificationListener.GOOGLE_MAPS, notification("Rerouting…", "", Notification.CATEGORY_NAVIGATION, ongoing = true)),
        )
        assertTrue(app.diag.lines().any { "Rerouting…" in it })
    }

    private fun maps(title: String, text: String) =
        posted(PhoneNotificationListener.GOOGLE_MAPS, notification(title, text, ongoing = true))

    @Test fun `no turn stays on the map once notification access is gone`() {
        service.onNotificationPosted(posted(PhoneNotificationListener.GOOGLE_MAPS, turn))
        service.onListenerDisconnected()
        assertNull(NavigationState.maneuver.value)
    }

    @Test fun `names in ongoing shared trips never reach the log`() {
        for ((title, text) in listOf(
            "Asha Rao" to "Arriving at 10:42",
            "Asha Rao is sharing their trip" to "Arriving in 12 min",
            "Sharing trip progress" to "Asha Rao can see when you arrive",
            "Sharing location" to "With Asha Rao",
            "Asha Rao" to "4.5 km away",
            "On the way to Asha Rao" to "Arriving at 10:42",
            "Continue sharing with Asha Rao?" to "Tap to choose",
        )) {
            // Twice: the second time it is already followed.
            repeat(2) { service.onNotificationPosted(maps(title, text)) }
            service.onNotificationRemoved(maps(title, text))
        }
        assertFalse(logged().filter { "Asha" in it }.toString(), logged().any { "Asha" in it })
    }

    @Test fun `later texts of a navigation notification without a category are logged`() {
        service.onNotificationPosted(maps("350 m", "Turn left onto MG Road"))
        service.onNotificationPosted(maps("Rerouting…", ""))
        assertTrue(app.diag.lines().any { "MG Road" in it })
        assertTrue(app.diag.lines().any { "Rerouting…" in it })
        service.onNotificationRemoved(maps("Rerouting…", ""))
        service.onNotificationPosted(maps("Sharing location", "With Asha Rao"))
        assertFalse(app.diag.lines().any { "Asha" in it })
    }

    /** Google Maps' notification while it navigates, as the rider's phone gets it. */
    private fun navigation(title: String = "350 m", text: String = "Turn left onto MG Road", vararg buttons: Pair<String, PendingIntent>): StatusBarNotification {
        val n = Notification.Builder(app, "c").setContentTitle(title).setContentText(text).setSubText("21 min · 8.6 km · 9:15 pm ETA")
            .setCategory(Notification.CATEGORY_NAVIGATION).setOngoing(true)
        for ((name, press) in buttons) n.addAction(Notification.Action.Builder(null as Icon?, name, press).build())
        return posted(PhoneNotificationListener.GOOGLE_MAPS, n.build())
    }

    private fun startedApp(): Intent? = shadowOf(app).nextStartedActivity

    @Test fun `after Start in this app, the first turn brings it back to the front, once`() {
        ShadowSettings.setCanDrawOverlays(true)
        NavigationState.startedHere()
        service.onNotificationPosted(navigation("Starting navigation…", ""))
        assertNull("not before Google Maps leads", startedApp())
        service.onNotificationPosted(navigation())
        val back = startedApp()!!
        assertEquals(MainActivity::class.java.name, back.component!!.className)
        // Without the second flag, Google Maps would shrink into a small window on top of our map.
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION, back.flags)
        assertTrue(app.diag.lines().any { "back to the front" in it })
        service.onNotificationPosted(navigation("300 m"))
        assertNull("the rider may look at other apps", startedApp())
    }

    @Test fun `it stays away without the permission, without a start here, and long after one`() {
        ShadowSettings.setCanDrawOverlays(false)
        NavigationState.startedHere()
        service.onNotificationPosted(navigation())
        assertNull(startedApp())
        assertTrue("the diagnostics say why", app.diag.lines().any { "not allowed to come to the front" in it })
        ShadowSettings.setCanDrawOverlays(true)
        service.onNotificationPosted(navigation("300 m"))
        assertNull(startedApp())
        NavigationState.startedHere()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(6))
        service.onNotificationPosted(navigation("200 m"))
        assertNull(startedApp())
    }

    @Test fun `navigation goes on while Google Maps looks for a new way, and ends with its notification`() {
        service.onNotificationPosted(navigation())
        assertTrue(NavigationState.active.value)
        service.onNotificationPosted(navigation("Rerouting…", ""))
        assertTrue(NavigationState.active.value)
        assertNull(NavigationState.maneuver.value)
        service.onNotificationRemoved(navigation("Rerouting…", ""))
        assertFalse(NavigationState.active.value)
    }

    @Test fun `finds Google Maps' own button to end the navigation, and no other one`() {
        fun press(name: String) = PendingIntent.getBroadcast(app, 0, Intent(name), PendingIntent.FLAG_IMMUTABLE)
        service.onNotificationPosted(navigation(buttons = arrayOf("Add stop" to press("add"), "Stop sharing" to press("sharing"), "Exit navigation" to press("exit"))))
        assertEquals("exit", shadowOf(NavigationState.exit!!).savedIntent.action)
        assertTrue("for the diagnostics", app.diag.lines().any { "buttons=Add stop, Stop sharing, Exit navigation" in it })
        service.onNotificationPosted(navigation("300 m", buttons = arrayOf("Send ETA" to press("share"))))
        assertNull(NavigationState.exit)
    }

    /** Another notification of Google Maps, next to the one for the navigation. */
    private fun friend(): StatusBarNotification {
        val n = Notification.Builder(app, "c").setContentTitle("Asha Rao").setContentText("Arriving at 10:42").setOngoing(true)
        return StatusBarNotification(PhoneNotificationListener.GOOGLE_MAPS, PhoneNotificationListener.GOOGLE_MAPS, 2, null, 1000, 1, 0, n.build(), Process.myUserHandle(), 0L)
    }

    @Test fun `a friend's shared trip is no navigation, and doesn't disturb one`() {
        service.onNotificationPosted(friend())
        assertFalse(NavigationState.active.value)
        assertNull(NavigationState.maneuver.value)
        service.onNotificationPosted(navigation())
        service.onNotificationPosted(friend())
        assertEquals(ManeuverType.TURN_LEFT, NavigationState.maneuver.value!!.type)
        service.onNotificationRemoved(friend())
        assertTrue(NavigationState.active.value)
    }

    @Test fun `what Google Maps says when it isn't a turn is kept in its own words`() {
        service.onNotificationPosted(navigation())
        service.onNotificationPosted(navigation("Searching for GPS…", ""))
        assertEquals("Searching for GPS…", NavigationState.words.value)
        service.onNotificationPosted(navigation("Rerouting…", ""))
        assertEquals("Rerouting…", NavigationState.words.value)
    }

    @Test fun `the line on the map gets Google Maps' remaining distance, and goes when the navigation ends`() {
        val routes = javaClass.getResource("/google/routes-answer.json")!!.readText()
        app.web = Web { _, _, _ -> Web.Answer(200, routes) }
        app.mapKey.save("AIzaSyA0000000000000000000000000000000")
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLastKnownLocation(
            LocationManager.GPS_PROVIDER, Location(LocationManager.GPS_PROVIDER).apply { elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() },
        )
        app.routePlanner.start(Trip("Home", listOf(Stop("id", "home"))))
        val end = System.currentTimeMillis() + 5_000
        while (app.routePlanner.plan.value !is Plan.Ready && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        app.routePlanner.ride()
        assertEquals(19_900, app.routePlanner.line.value!!.meters)
        service.onNotificationPosted(posted(PhoneNotificationListener.GOOGLE_MAPS, turn.also { it.extras.putCharSequence(Notification.EXTRA_SUB_TEXT, "30 min · 15.3 km · 9:15 pm ETA") }))
        assertEquals(15_400, app.routePlanner.line.value!!.meters)
        service.onNotificationRemoved(posted(PhoneNotificationListener.GOOGLE_MAPS, turn))
        assertNull(app.routePlanner.line.value)
    }

    @Test fun `a friend's photo is never kept`() {
        val photo = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val exit = PendingIntent.getBroadcast(app, 0, Intent("exit"), PendingIntent.FLAG_IMMUTABLE)

        // Without category navigation, even with an exit button and a large icon.
        val noCategory = Notification.Builder(app, "c").setContentTitle("350 m").setContentText("Turn left onto MG Road")
            .setOngoing(true).setLargeIcon(Icon.createWithBitmap(photo))
            .addAction(Notification.Action.Builder(null as Icon?, "Exit navigation", exit).build()).build()
        service.onNotificationPosted(posted(PhoneNotificationListener.GOOGLE_MAPS, noCategory))
        assertTrue(app.turnPictures.all().isEmpty())

        // With category navigation, but without the exit button.
        val noExit = Notification.Builder(app, "c").setContentTitle("350 m").setContentText("Turn left onto MG Road")
            .setCategory(Notification.CATEGORY_NAVIGATION).setOngoing(true).setLargeIcon(Icon.createWithBitmap(photo))
            .addAction(Notification.Action.Builder(null as Icon?, "Stop sharing", exit).build()).build()
        service.onNotificationPosted(posted(PhoneNotificationListener.GOOGLE_MAPS, noExit))
        assertTrue(app.turnPictures.all().isEmpty())

        // A friend's shared trip with a profile photo.
        val shared = Notification.Builder(app, "c").setContentTitle("Asha Rao").setContentText("4.5 km away")
            .setOngoing(true).setLargeIcon(Icon.createWithBitmap(photo)).build()
        service.onNotificationPosted(posted(PhoneNotificationListener.GOOGLE_MAPS, shared))
        assertTrue(app.turnPictures.all().isEmpty())
    }

    private fun arriving(title: String, text: String?, sub: String): StatusBarNotification {
        val n = Notification.Builder(app, "c").setContentTitle(title).setContentText(text).setSubText(sub)
            .setCategory(Notification.CATEGORY_NAVIGATION).setOngoing(true).build()
        return posted(PhoneNotificationListener.GOOGLE_MAPS, n)
    }

    @Test fun `the last step becomes destination when nothing is left behind it, and not far away`() {
        service.onNotificationPosted(arriving("5.3 km", "Lalbagh", "12 min · 5.3 km · 3:24 pm ETA"))
        assertEquals(ManeuverType.UNKNOWN, NavigationState.maneuver.value!!.type)

        service.onNotificationPosted(arriving("20 m", "Turn left", "0 min · 20 m · 3:12 pm ETA"))
        assertEquals(ManeuverType.TURN_LEFT, NavigationState.maneuver.value!!.type)

        service.onNotificationPosted(arriving("20 m", "Lalbagh", "0 min · 20 m · 3:12 pm ETA"))
        assertEquals(ManeuverType.DESTINATION, NavigationState.maneuver.value!!.type)

        val noDist = arriving("", "Lalbagh", "0 min · 20 m · 3:12 pm ETA")
        service.onNotificationPosted(noDist)
        assertEquals(ManeuverType.DESTINATION, NavigationState.maneuver.value!!.type)
        assertNull(NavigationState.maneuver.value!!.distance)

        service.onNotificationRemoved(noDist)
        assertFalse(NavigationState.active.value)
        assertNull(NavigationState.maneuver.value)
    }

    @Test fun `the destination's name stays out of the diagnostics`() {
        val home = "Asha Niwas, Laxmi Road, Pune"
        service.onNotificationPosted(arriving("350 m", home, "2 min · 350 m · 3:11 pm ETA"))
        service.onNotificationPosted(arriving("20 m", home, "0 min · 20 m · 3:12 pm ETA"))
        service.onNotificationPosted(arriving("", "Asha Niwas", "0 min · 20 m · 3:12 pm ETA"))
        assertEquals(emptyList<String>(), logged().filter { "Asha" in it || "Laxmi" in it })
        assertTrue(logged().any { "title=\"20 m\" text=(destination)" in it && "DESTINATION 20 m" in it })

        // Google's own words stay, and so do the roads before.
        service.onNotificationPosted(arriving("20 m", "Turn left", "0 min · 20 m · 3:12 pm ETA"))
        service.onNotificationPosted(arriving("4.9 km", "NH 48", "12 min · 6.1 km · 3:13 pm ETA"))
        assertTrue(logged().any { "\"Turn left\"" in it })
        assertTrue(logged().any { "\"NH 48\"" in it })
    }
}

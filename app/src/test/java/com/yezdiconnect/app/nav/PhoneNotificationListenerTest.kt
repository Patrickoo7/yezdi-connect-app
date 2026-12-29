package com.yezdiconnect.app.nav

import android.app.Notification
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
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

    // NavigationState is a process-wide object: don't inherit another test's turn.
    @Before fun noTurn() = NavigationState.update(null)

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
}

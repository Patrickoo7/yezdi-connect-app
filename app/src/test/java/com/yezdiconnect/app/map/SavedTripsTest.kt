package com.yezdiconnect.app.map

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class SavedTripsTest {
    private val app = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val home = Trip("Home", listOf(Stop("id-1", "my street 5")))
    private val tour = Trip("Ghats", listOf(Stop("id-2", "lonavala"), Stop("id-3", "mahabaleshwar")))

    @Test fun `places and trips are still there after a restart, in the order they were saved`() {
        SavedTrips(app).apply { save(home); save(tour) }
        assertEquals(listOf(home, tour), SavedTrips(app).trips.value)
        SavedTrips(app).remove(home)
        assertEquals(listOf(tour), SavedTrips(app).trips.value)
    }

    @Test fun `saving under the same name replaces the old one in its place`() {
        val saved = SavedTrips(app).apply { save(home); save(tour) }
        val moved = Trip("home", listOf(Stop("id-9", "new street 1")))
        saved.save(moved)
        assertEquals(listOf(moved, tour), saved.trips.value)
    }

    @Test fun `a damaged list doesn't end the app`() {
        val prefs = app.getSharedPreferences("map", Context.MODE_PRIVATE)
        for (text in listOf("{", "[{}]", """[{"name":"x","stops":[]}]""")) {
            prefs.edit().putString("saved", text).commit()
            val saved = SavedTrips(app)
            assertEquals(text, emptyList<Trip>(), saved.trips.value)
            saved.save(home)
            assertEquals(listOf(home), SavedTrips(app).trips.value)
            saved.remove(home)
        }
    }

    @Test fun `Google Maps gets the exact places in their order, for a two-wheeler`() {
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=my%20street%205&destination_place_id=id-1&travelmode=two-wheeler&dir_action=navigate",
            googleMapsAlong(home.stops).toString(),
        )
        val three = listOf(Stop("id-2", "lonavala | food"), Stop("id-4", "panchgani"), Stop("id-3", "mahabaleshwar"))
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=mahabaleshwar&destination_place_id=id-3" +
                "&waypoints=lonavala%20%20%20food%7Cpanchgani&waypoint_place_ids=id-2%7Cid-4&travelmode=two-wheeler&dir_action=navigate",
            googleMapsAlong(three).toString(),
        )
        assertEquals("google.navigation:q=shaniwar%20wada%20%26%20co&mode=l", googleMapsTo("shaniwar wada & co").toString())
    }
}

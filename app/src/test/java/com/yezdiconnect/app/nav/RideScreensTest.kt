package com.yezdiconnect.app.nav

import com.yezdiconnect.app.nav.RideScreen.LATER
import com.yezdiconnect.app.nav.RideScreen.MAP
import com.yezdiconnect.app.nav.RideScreen.NOW
import com.yezdiconnect.app.nav.RideScreen.REST
import org.junit.Assert.assertEquals
import org.junit.Test

class RideScreensTest {
    private val screens = RideScreens()
    private var now = 0L

    /** What the phone shows [after] seconds later, when Google Maps says this. */
    private fun shows(distance: String, instruction: String = "Turn left onto MG Road", kmh: Double? = 50.0, onDash: Boolean = true, after: Int = 1): RideScreen {
        now += after * 1_000L
        return screens.next(ManeuverParser.parse(distance, instruction, picture = true), kmh, onDash, now)
    }

    @Test fun `a new step shows for 8 seconds, then the screen rests until 30 seconds before the turn`() {
        assertEquals(LATER, shows("2.4 km"))
        assertEquals(LATER, shows("2.3 km", after = 7))
        assertEquals(REST, shows("2.3 km", after = 1))
        assertEquals("33 s away at 50 km/h", REST, shows("450 m"))
        assertEquals("29 s away", NOW, shows("400 m"))
    }

    @Test fun `for a slow bike 200 m are near enough`() {
        shows("900 m", kmh = 10.0)
        assertEquals(REST, shows("250 m", kmh = 10.0, after = 8))
        assertEquals(NOW, shows("200 m", kmh = 10.0))
    }

    @Test fun `braking before the turn doesn't send the screen back to rest`() {
        shows("2.4 km")
        assertEquals(NOW, shows("400 m", after = 8))
        assertEquals(NOW, shows("350 m", kmh = 15.0, after = 20))
    }

    @Test fun `the step after a turn is new, also when it reads the same`() {
        shows("300 m")
        assertEquals(NOW, shows("50 m", after = 20))
        assertEquals(LATER, shows("1.8 km"))
        assertEquals(REST, shows("1.7 km", after = 8))
        assertEquals("another turn", LATER, shows("1.7 km", "Turn right onto FC Road"))
    }

    @Test fun `without the dash the phone never rests`() {
        shows("2.4 km", onDash = false)
        assertEquals(LATER, shows("1.2 km", onDash = false, after = 90))
        assertEquals("the dash is back", REST, shows("1.2 km"))
    }

    @Test fun `after standing for a minute the screen rests, and it wakes up when the bike moves`() {
        shows("120 m", kmh = 0.0)
        assertEquals("a red light", NOW, shows("120 m", kmh = 0.0, after = 59))
        assertEquals(REST, shows("120 m", kmh = 0.0))
        assertEquals(NOW, shows("120 m", kmh = 4.0))
        assertEquals("nobody knows whether it stands", NOW, shows("120 m", kmh = null, after = 300))
    }

    @Test fun `near a turn that the app can't read, the map shows the way`() {
        assertEquals(LATER, shows("2.4 km", "NH 48"))
        assertEquals(REST, shows("2.3 km", "NH 48", after = 8))
        assertEquals(MAP, shows("300 m", "NH 48"))
    }

    @Test fun `without a distance there is something to read`() {
        assertEquals("Rerouting", NOW, screens.next(null, 50.0, true, 1_000))
        assertEquals(NOW, screens.next(null, 0.0, true, 200_000))
    }
}

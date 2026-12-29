package com.yezdiconnect.app.dash

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.nav.ManeuverParser
import com.yezdiconnect.app.nav.ManeuverType.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class DashArrowsTest {
    private val app = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val arrows = DashArrows(app)
    private val nothing = 100

    @Test fun `the arrows from the photos are known, others show only the distance`() {
        assertEquals(listOf(1, 5, 13), listOf(STRAIGHT, TURN_LEFT, SLIGHT_LEFT).map(arrows::number))
        for (unknown in listOf(TURN_RIGHT, SLIGHT_RIGHT, SHARP_RIGHT, KEEP_RIGHT, U_TURN, ROUNDABOUT, MERGE, DESTINATION, UNKNOWN)) {
            assertEquals("$unknown", nothing, arrows.number(unknown))
        }
        assertFalse(arrows.tested.value)
    }

    @Test fun `an arrow in the same direction stands in for one that isn't known`() {
        assertEquals(5, arrows.number(SHARP_LEFT))
        assertEquals(13, arrows.number(KEEP_LEFT))
    }

    @Test fun `what the rider sees in the arrow test counts, also after a restart`() {
        arrows.save(mapOf(3 to TURN_RIGHT, 7 to SHARP_LEFT, 9 to TURN_RIGHT, 14 to SLIGHT_RIGHT, 20 to UNKNOWN))
        val again = DashArrows(app)
        assertTrue(again.tested.value)
        assertEquals("the first one found", 3, again.number(TURN_RIGHT))
        assertEquals("stands in", 3, again.number(SHARP_RIGHT))
        assertEquals(14, again.number(KEEP_RIGHT))
        assertEquals(7, again.number(SHARP_LEFT))
        assertEquals("the one that shows no arrow", 20, again.number(U_TURN))
        assertEquals("not seen in the test, so as before", 5, again.number(TURN_LEFT))
    }

    @Test fun `a second test corrects the first, and one given up early keeps the rest`() {
        arrows.save(mapOf(3 to TURN_RIGHT, 30 to U_TURN))
        arrows.save(mapOf(8 to TURN_RIGHT))
        assertEquals(8, arrows.number(TURN_RIGHT))
        assertEquals(30, arrows.number(U_TURN))
    }

    @Test fun `a wrong tap can't change the arrows known from the photos`() {
        arrows.save(mapOf(7 to TURN_LEFT, 8 to STRAIGHT, 9 to SLIGHT_LEFT))
        assertEquals(listOf(1, 5, 13), listOf(STRAIGHT, TURN_LEFT, SLIGHT_LEFT).map(arrows::number))
    }

    @Test fun `a turn from Google Maps becomes what the dash shows`() {
        val turn = ManeuverParser.parse("350 m", "Turn left onto MG Road", null, "21 min · 8.6 km · 9:15 pm ETA")!!
        assertEquals(DashFrame(5, 350, 8_600), arrows.frame(turn))
        val start = ManeuverParser.parse("", "Head south", null, "23 min · 9.4 km · 9:15 pm ETA")!!
        assertEquals("no distance yet", DashFrame(1, 0, 9_400), arrows.frame(start))
    }
}
